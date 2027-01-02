// Apache-2.0
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { build } from 'esbuild';
import { exportPKCS8, generateKeyPair, jwtVerify } from 'jose';
import { convertV4MiniflareOptions, Miniflare } from 'miniflare';

const origin = 'https://feedback.example.test';
const feedbackPath = '/v1/apps/fittee/feedback';
const body = '  意见 😃\r\nrepo=elsewhere&issue=99\n末行  \n';
const id = 'a'.repeat(32);
const issue = 'https://api.github.com/repos/Flo-Ari/fittee/issues/5/comments';
const tokenEndpoint = 'https://api.github.com/app/installations/23/access_tokens';
const repositoryId = 1512732986;
const { privateKey, publicKey } = await generateKeyPair('RS256', { extractable: true });
const script = (await build({
  entryPoints: [fileURLToPath(new URL('worker.js', import.meta.url))],
  bundle: true, format: 'esm', write: false, external: ['./build/fittee_feedback_bg.wasm'],
})).outputFiles[0].text;
const wasm = await readFile(new URL('./build/fittee_feedback_bg.wasm', import.meta.url));
const bindings = {
  FEEDBACK_ENABLED: 'true',
  FEEDBACK_ORIGIN: origin,
  GITHUB_APP_ID: '41',
  GITHUB_APP_PRIVATE_KEY: await exportPKCS8(privateKey),
  GITHUB_INSTALLATION_ID: '23',
};

async function fixture(t, {
  post = () => new Response(null, { status: 201 }),
  installation = () => Response.json({ token: 'ghs_isolated_fixture' }, { status: 201 }),
  overrides = {},
  legacy,
} = {}) {
  const persistence = await mkdtemp(join(tmpdir(), 'fittee-feedback-test-'));
  const upstreamErrors = [];
  const calls = [];
  let mf;
  function start(legacy) {
    mf = new Miniflare(convertV4MiniflareOptions({
      name: 'fittee-feedback-fixture', modules: legacy ? [
        { type: 'ESModule', path: 'worker.js', contents: legacy },
      ] : [
        { type: 'ESModule', path: 'worker.js', contents: script },
        { type: 'CompiledWasm', path: 'build/fittee_feedback_bg.wasm', contents: wasm },
      ], compatibilityDate: '2026-12-01',
      durableObjects: { FEEDBACK: { className: 'FeedbackLedger', useSQLite: true } },
      resourcePersistencePath: persistence,
      ratelimits: { FEEDBACK_REQUESTS: { namespace_id: '1512732986', simple: { limit: 12, period: 60 } } },
      bindings: { ...bindings, ...overrides },
      outboundService: async request => {
        calls.push(request.url);
        try {
          assert.equal(request.method, 'POST');
          const authorization = request.headers.get('Authorization');
          if (request.url === tokenEndpoint) {
            await jwtVerify(authorization.slice('Bearer '.length), publicKey, { issuer: '41', algorithms: ['RS256'] });
            assert.deepEqual(await request.json(), { repository_ids: [repositoryId], permissions: { issues: 'write' } });
            return await installation();
          }
          assert.equal(request.url, issue);
          assert.equal(request.headers.get('X-GitHub-Api-Version'), '2026-03-10');
          assert.equal(authorization, 'Bearer ghs_isolated_fixture');
          assert.deepEqual(await request.json(), { body });
        } catch (error) {
          upstreamErrors.push(error);
          return new Response(null, { status: 500 });
        }
        return post();
      },
    }));
  }
  start(legacy);
  t.after(async () => {
    await mf.dispose();
    await rm(persistence, { recursive: true, force: true });
    assert.deepEqual(upstreamErrors, []);
  });

  const fetch = (path, init) => mf.dispatchFetch(new URL(path, origin), init);
  return {
    calls, fetch,
    async restart() { await mf.dispose(); start(); },
    send({ path = feedbackPath, key = id, payload = { body }, headers = {} } = {}) {
      return fetch(path, {
        method: 'POST', body: JSON.stringify(payload),
        headers: { 'Idempotency-Key': key, 'Content-Type': 'application/json', ...headers },
      });
    },
    comments: () => calls.filter(url => url === issue).length,
  };
}

test('sends the exact text without a user session and replays a receipt after restarting', async t => {
  const f = await fixture(t);
  assert.equal((await f.fetch('/healthz')).status, 200);
  assert.deepEqual(f.calls, []);
  const sent = await f.send();
  assert.equal(sent.status, 201);
  assert.deepEqual(await sent.json(), { status: 'sent', submissionId: id });
  await f.restart();
  const replay = await f.send();
  assert.equal(replay.status, 200);
  assert.deepEqual(await replay.json(), { status: 'sent', submissionId: id });
  assert.equal((await f.send({ payload: { body: `edited ${body}` } })).status, 409);
  assert.deepEqual(f.calls, [tokenEndpoint, issue]);
});

test('rejects unrelated routes, user credentials, extra data and oversized bodies', async t => {
  const f = await fixture(t);
  for (const path of [
    '/v1/apps/bookee/feedback', '/v1/apps/prombee/feedback', '/v1/apps/fittee/auth/start',
    '/v1/auth/github?code=fixture', '/v1/feedback', `${feedbackPath}?issue=99`, `${feedbackPath}/99`,
    `https://other.example.test${feedbackPath}`,
  ]) assert.equal((await f.send({ path })).status, 404, path);
  assert.equal((await f.fetch(feedbackPath)).status, 405);
  assert.equal((await f.send({ key: '../other-issue' })).status, 400);
  assert.equal((await f.send({ headers: { Authorization: 'Bearer legacy-fixture' } })).status, 400);
  for (const payload of [
    { body, issue: 99 }, { body, repository: 'Flo-Ari/fittee' }, { body, app: 'fittee' },
    { body: ' '.repeat(300) }, { body: '中'.repeat(6000) }, { body: '\ud800' },
  ]) assert.equal((await f.send({ payload })).status, 422);
  const oversized = await f.fetch(feedbackPath, {
    method: 'POST', body: `${' '.repeat(100_001)}${JSON.stringify({ body })}`,
    headers: { 'Idempotency-Key': id, 'Content-Type': 'application/json' },
  });
  assert.equal(oversized.status, 422);
  assert.deepEqual(f.calls, []);
  // The Origin header is irrelevant to routing or authorization.
  assert.equal((await f.send({ headers: { Origin: 'https://example.test' } })).status, 201);
});

test('blocks disabled or unconfigured deployments and enforces request rate limits', async t => {
  const disabled = await fixture(t, { overrides: { FEEDBACK_ENABLED: '' } });
  const incomplete = await fixture(t, { overrides: { GITHUB_APP_PRIVATE_KEY: '' } });
  for (const f of [disabled, incomplete]) {
    assert.equal((await f.fetch('/healthz')).status, 503);
    assert.equal((await f.send()).status, 503);
    assert.deepEqual(f.calls, []);
  }
  const active = await fixture(t);
  assert.equal((await active.fetch('/healthz', { method: 'POST' })).status, 405);
  for (let i = 0; i < 12; i++) assert.equal((await active.send({ key: 'invalid' })).status, 400);
  assert.equal((await active.send()).status, 429);
  assert.deepEqual(active.calls, []);
});

test('reserves before fetching a token, then never repeats an ambiguous upstream write', async t => {
  const { promise: tokenStarted, resolve: startToken } = Promise.withResolvers();
  const { promise: tokenGate, resolve: releaseToken } = Promise.withResolvers();
  const { promise: writeStarted, resolve: startWrite } = Promise.withResolvers();
  const { promise: writeGate, resolve: releaseWrite } = Promise.withResolvers();
  const f = await fixture(t, {
    installation: async () => {
      startToken();
      await tokenGate;
      return Response.json({ token: 'ghs_isolated_fixture' }, { status: 201 });
    },
    post: async () => {
      startWrite();
      await writeGate;
      return new Response(null, { status: 502 });
    },
  });
  const first = f.send();
  try {
    await Promise.race([tokenStarted, first.then(() => assert.fail('did not request an installation token'))]);
    assert.equal((await f.send()).status, 202);
    assert.deepEqual(f.calls, [tokenEndpoint]);
    releaseToken();
    await Promise.race([writeStarted, first.then(() => assert.fail('did not reach the GitHub fixture'))]);
    assert.equal((await f.send()).status, 202);
    assert.equal(f.comments(), 1);
  } finally {
    releaseToken();
    releaseWrite();
  }
  assert.equal((await first).status, 202);
  await f.restart();
  assert.equal((await f.send()).status, 202);
  assert.deepEqual(f.calls, [tokenEndpoint, issue]);
});

test('keeps a failed operation bound to its original text and replays a definite rejection', async t => {
  let attempts = 0;
  const f = await fixture(t, { post: () => new Response(null, { status: attempts++ === 0 ? 401 : 422 }) });
  assert.equal((await f.send()).status, 503);
  assert.equal((await f.send({ payload: { body: 'different text' } })).status, 409);
  const rejected = await f.send();
  assert.equal(rejected.status, 422);
  assert.deepEqual(await rejected.json(), { status: 'rejected', submissionId: id });
  assert.equal((await f.send()).status, 422);
  assert.equal(f.comments(), 2);
});

test('respects upstream cooldown and never follows comment redirects', async t => {
  const throttled = await fixture(t, { post: () => new Response(null, { status: 429, headers: { 'Retry-After': '300' } }) });
  assert.equal((await throttled.send()).status, 429);
  await throttled.restart();
  assert.equal((await throttled.send()).status, 429);
  assert.equal(throttled.comments(), 1);
  const redirected = await fixture(t, { post: () => Response.redirect('https://another.example.test/issues/99/comments') });
  assert.equal((await redirected.send()).status, 202);
  assert.equal((await redirected.send()).status, 202);
  assert.deepEqual(redirected.calls, [tokenEndpoint, issue]);
});

test('caps concurrent new reservations globally across IPs without charging for replay', async t => {
  const f = await fixture(t);
  const request = index => f.send({ key: index.toString(16).padStart(32, '0'), headers: { 'CF-Connecting-IP': `192.0.2.${index + 1}` } });
  const responses = await Promise.all(Array.from({ length: 13 }, (_, i) => request(i)));
  assert.deepEqual(responses.map(response => response.status).sort(), [...Array(12).fill(201), 429]);
  assert.equal((await request(responses.findIndex(response => response.status === 201))).status, 200);
  assert.equal(f.comments(), 12);
});

test('reopens the previous Worker’s SQLite KV ledger without repeating a sent comment', async t => {
  const hash = createHash('sha256').update(body).digest('hex');
  const legacy = `
    export default {
      fetch(request, env) { return env.FEEDBACK.getByName('/repos/Flo-Ari/fittee/issues/5').fetch(request); }
    };
    export class FeedbackLedger {
      constructor(ctx) { this.storage = ctx.storage; }
      fetch() {
        this.storage.transactionSync(() => {
          this.storage.kv.put('operation:${id}', { hash: '${hash}', status: 'sent' });
          this.storage.kv.put('rate:retry-after', Date.now() + 300_000);
        });
        return new Response(null, { status: 201 });
      }
    }
  `;
  const f = await fixture(t, { legacy });
  assert.equal((await f.fetch('/seed')).status, 201);
  await f.restart();
  const replay = await f.send();
  assert.equal(replay.status, 200);
  assert.deepEqual(await replay.json(), { submissionId: id, status: 'sent' });
  assert.equal((await f.send({ key: 'b'.repeat(32) })).status, 429);
  assert.deepEqual(f.calls, []);
});
