// Apache-2.0
import { importPKCS8, SignJWT } from 'jose';

export async function admit(env, key) {
  return (await env.FEEDBACK_REQUESTS.limit({ key })).success;
}

export function forward(env, issue, request) {
  return env.FEEDBACK.getByName(issue).fetch(request);
}

export async function read_bytes(request, limit) {
  if (!request.body || Number(request.headers.get('Content-Length')) > limit) return null;
  const buffer = new Uint8Array(limit);
  const reader = request.body.getReader();
  let size = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) return buffer.subarray(0, size);
      if (size + value.length > limit) {
        await reader.cancel();
        return null;
      }
      buffer.set(value, size);
      size += value.length;
    }
  } finally {
    reader.releaseLock();
  }
}

export async function sign_assertion(pem, issuer, issued, expires) {
  const key = await importPKCS8(pem, 'RS256');
  return new SignJWT({})
    .setProtectedHeader({ alg: 'RS256' })
    .setIssuer(issuer)
    .setIssuedAt(issued)
    .setExpirationTime(expires)
    .sign(key);
}

export function github(path, token, body) {
  return fetch('https://api.github.com' + path, {
    method: 'POST',
    redirect: 'manual',
    signal: AbortSignal.timeout(10_000),
    headers: {
      Authorization: 'Bearer ' + token,
      Accept: 'application/vnd.github+json',
      'Content-Type': 'application/json',
      'User-Agent': 'Fittee-feedback',
      'X-GitHub-Api-Version': '2026-03-10',
    },
    body,
  });
}

export const read_json = response => response.json();
export const transaction = (storage, callback) => storage.transactionSync(callback);
export const get = (storage, key) => storage.kv.get(key);
export const put = (storage, key, value) => storage.kv.put(key, value);
