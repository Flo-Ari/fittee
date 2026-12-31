// Apache-2.0
import { importPKCS8, SignJWT } from 'jose';

const api = 'https://api.github.com';
const issue = '/repos/Flo-Ari/fittee/issues/5';
const repositoryId = 1512732986;
const feedbackPath = '/v1/apps/fittee/feedback';
const idPattern = /^[a-f0-9]{32}$/;
const encoder = new TextEncoder();
const maxBodyBytes = 16_384;
const maxRequestBytes = 100_000;
const minuteLimit = 12;
const dailyLimit = 60;
const json = (status, body = {}) => Response.json(body, { status, headers: { 'Cache-Control': 'no-store' } });
const receipt = (code, submissionId, status) => json(code, { submissionId, status });

async function bodyHash(body) {
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', encoder.encode(body)));
  return Array.from(digest, byte => byte.toString(16).padStart(2, '0')).join('');
}

function github(path, authorization, payload) {
  return fetch(api + path, {
    method: 'POST',
    redirect: 'manual',
    signal: AbortSignal.timeout(10_000),
    headers: {
      Authorization: authorization,
      Accept: 'application/vnd.github+json',
      'Content-Type': 'application/json',
      'User-Agent': 'Fittee-feedback',
      'X-GitHub-Api-Version': '2026-03-10',
    },
    body: JSON.stringify(payload),
  });
}

async function readBody(request) {
  if (!request.body || Number(request.headers.get('Content-Length')) > maxRequestBytes) return null;
  const buffer = new Uint8Array(maxRequestBytes);
  const reader = request.body.getReader();
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      if (size + value.length > maxRequestBytes) {
        await reader.cancel();
        return null;
      }
      buffer.set(value, size);
      size += value.length;
    }
    const value = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(buffer.subarray(0, size)));
    if (!value || typeof value.body !== 'string' || Object.keys(value).length !== 1) return null;
    const { body } = value;
    return body.isWellFormed() && body.trim() && encoder.encode(body).length <= maxBodyBytes ? body : null;
  } catch {
    return null;
  } finally {
    reader.releaseLock();
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const health = url.pathname === '/healthz';
    if (url.search || (!health && url.pathname !== feedbackPath)) return json(404);
    if (request.method !== (health ? 'GET' : 'POST')) return json(405);
    if (env.FEEDBACK_ENABLED !== 'true' || !env.FEEDBACK_ORIGIN || !/^[1-9]\d*$/.test(env.GITHUB_APP_ID ?? '') ||
        !env.GITHUB_APP_PRIVATE_KEY ||
        !/^[1-9]\d*$/.test(env.GITHUB_INSTALLATION_ID ?? '')) return json(503);
    if (url.protocol !== 'https:' || url.origin !== env.FEEDBACK_ORIGIN) return json(404);
    if (health) return json(200, { status: 'ok' });
    try {
      const ip = request.headers.get('CF-Connecting-IP') ?? 'unknown';
      if (!(await env.FEEDBACK_REQUESTS.limit({ key: ip })).success) return json(429);
      return await env.FEEDBACK.getByName(issue).fetch(request);
    } catch {
      return json(503);
    }
  },
};

export class FeedbackLedger {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.storage = ctx.storage.kv;
    this.env = env;
  }

  async installationToken() {
    const env = this.env;
    const key = await importPKCS8(env.GITHUB_APP_PRIVATE_KEY, 'RS256');
    const now = Math.floor(Date.now() / 1000);
    const assertion = await new SignJWT({})
      .setProtectedHeader({ alg: 'RS256' })
      .setIssuer(env.GITHUB_APP_ID)
      .setIssuedAt(now - 60)
      .setExpirationTime(now + 540)
      .sign(key);
    const response = await github(`/app/installations/${env.GITHUB_INSTALLATION_ID}/access_tokens`,
      `Bearer ${assertion}`, { repository_ids: [repositoryId], permissions: { issues: 'write' } });
    if (response.status !== 201) throw new Error('Installation authorization unavailable');
    const { token } = await response.json();
    if (typeof token !== 'string' || !token.startsWith('ghs_')) throw new Error('Invalid installation token');
    return token;
  }

  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname !== feedbackPath || url.search || issue !== this.ctx.id.name) return json(404);
    if (request.method !== 'POST') return json(405);
    const id = request.headers.get('Idempotency-Key');
    if (request.headers.has('Authorization') || !idPattern.test(id ?? '') ||
        !/^application\/json(?:;|$)/i.test(request.headers.get('Content-Type') ?? '')) return json(400);
    const body = await readBody(request);
    if (body === null) return receipt(422, id, 'rejected');
    return this.submit(id, body);
  }

  reserve(key, id, operation, now) {
    return this.ctx.storage.transactionSync(() => {
      const existing = this.storage.get(key);
      if (existing) {
        if (existing.hash !== operation.hash) return receipt(409, id, 'conflict');
        if (existing.status === 'sent') return receipt(200, id, 'sent');
        if (existing.status === 'rejected') return receipt(422, id, 'rejected');
        if (existing.status !== 'retryable') return json(202);
      }
      if (now < (this.storage.get('rate:retry-after') ?? 0)) return json(429);
      const minute = Math.floor(now / 60_000);
      const day = Math.floor(now / 86_400_000);
      const minuteRate = this.storage.get('rate:minute');
      const dailyRate = this.storage.get('rate:day');
      const minuteCount = minuteRate?.minute === minute ? minuteRate.count : 0;
      const dailyCount = dailyRate?.day === day ? dailyRate.count : 0;
      if (minuteCount >= minuteLimit || dailyCount >= dailyLimit) return json(429);
      this.storage.put('rate:minute', { minute, count: minuteCount + 1 });
      this.storage.put('rate:day', { day, count: dailyCount + 1 });
      this.storage.put(key, operation);
      return null;
    });
  }

  async submit(id, body) {
    const key = `operation:${id}`;
    const operation = { hash: await bodyHash(body), status: 'pending' };
    const previous = this.reserve(key, id, operation, Date.now());
    if (previous) return previous;

    // The output gate persists the reservation and quota before any upstream call.
    let token;
    try {
      token = await this.installationToken();
    } catch {
      this.storage.put(key, { ...operation, status: 'retryable' });
      return json(503);
    }
    try {
      const result = await github(`${issue}/comments`, `Bearer ${token}`, { body });
      if (result.status === 201) {
        this.storage.put(key, { ...operation, status: 'sent' });
        return receipt(201, id, 'sent');
      }
      const retryAfter = Number(result.headers.get('Retry-After'));
      const primaryLimit = result.headers.get('X-RateLimit-Remaining') === '0';
      if (result.status === 429 || (result.status === 403 && (retryAfter > 0 || primaryLimit))) {
        const now = Date.now();
        const reset = primaryLimit ? Number(result.headers.get('X-RateLimit-Reset')) * 1000 : 0;
        this.ctx.storage.transactionSync(() => {
          const current = this.storage.get('rate:retry-after') ?? 0;
          this.storage.put('rate:retry-after', Math.max(now + (retryAfter || 60) * 1000, reset || 0, current));
          this.storage.put(key, { ...operation, status: 'retryable' });
        });
        return json(429);
      }
      if ([401, 403, 404, 410].includes(result.status)) {
        this.storage.put(key, { ...operation, status: 'retryable' });
        return json(503);
      }
      if ([400, 422].includes(result.status)) {
        this.storage.put(key, { ...operation, status: 'rejected' });
        return receipt(422, id, 'rejected');
      }
    } catch {
      // A network error after dispatch may have created a public comment.
    }
    return json(202);
  }
}
