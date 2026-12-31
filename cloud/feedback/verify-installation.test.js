// Apache-2.0
import assert from 'node:assert/strict';
import { generateKeyPairSync } from 'node:crypto';
import test from 'node:test';
import { verifyInstallation } from './verify-installation.js';

const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const pkcs8Pem = privateKey.export({ type: 'pkcs8', format: 'pem' });
const pkcs1Pem = privateKey.export({ type: 'pkcs1', format: 'pem' });
const permissions = { issues: 'write', metadata: 'read' };
const app = { id: 41, client_id: 'Iv1.fixture', owner: { login: 'Flo-Ari' }, permissions };
const installation = {
  id: 23,
  app_id: 41,
  account: { login: 'Flo-Ari' },
  repository_selection: 'selected',
  suspended_at: null,
  permissions,
};
const fittee = { id: 1512732986, full_name: 'Flo-Ari/fittee' };

function fixture({
  appInfo = app,
  installations = [installation],
  repositories = [fittee],
  totalCount = repositories.length,
  token = 'ghs_fixture',
} = {}) {
  const calls = [];
  const request = async (url, options) => {
    const parsed = new URL(url);
    assert.equal(parsed.origin, 'https://api.github.com');
    assert.equal(options.redirect, 'error');
    assert.equal(options.headers['X-GitHub-Api-Version'], '2026-03-10');
    const call = `${options.method} ${parsed.pathname}`;
    calls.push(call);
    switch (call) {
      case 'GET /app':
        return Response.json(appInfo);
      case 'GET /app/installations':
        return Response.json(installations);
      case 'POST /app/installations/23/access_tokens':
        assert.deepEqual(JSON.parse(options.body), { permissions: { metadata: 'read' } });
        return Response.json({ token }, { status: 201 });
      case 'GET /installation/repositories':
        assert.equal(options.headers.Authorization, `Bearer ${token}`);
        return Response.json({ total_count: totalCount, repositories });
      case 'DELETE /installation/token':
        assert.equal(options.headers.Authorization, `Bearer ${token}`);
        return new Response(null, { status: 204 });
      default:
        assert.fail(`Unexpected request: ${call}`);
    }
  };
  return { calls, request };
}

test('verifies with Client ID and raw PKCS#8 PEM, auto-discovers IDs, and revokes the metadata token', async () => {
  const { calls, request } = fixture();
  const result = await verifyInstallation('Iv1.fixture', pkcs8Pem, { request });
  assert.deepEqual(result, { appId: 41, clientId: 'Iv1.fixture', installationId: 23 });
  assert.deepEqual(calls, [
    'GET /app',
    'GET /app/installations',
    'POST /app/installations/23/access_tokens',
    'GET /installation/repositories',
    'DELETE /installation/token',
  ]);
});

test('verifies numeric App ID with PKCS#1 PEM inside JSON and validates expectedInstallationId', async () => {
  const secretJson = JSON.stringify({ GITHUB_APP_PRIVATE_KEY: pkcs1Pem });
  const ok = fixture();
  const result = await verifyInstallation('41', secretJson, { expectedInstallationId: '23', request: ok.request });
  assert.deepEqual(result, { appId: 41, clientId: 'Iv1.fixture', installationId: 23 });
  assert.equal(ok.calls.at(-1), 'DELETE /installation/token');

  const mismatch = fixture();
  await assert.rejects(
    verifyInstallation('41', secretJson, { expectedInstallationId: '99', request: mismatch.request }),
    /does not match GITHUB_INSTALLATION_ID/,
  );
  assert.ok(mismatch.calls.every(call => call.startsWith('GET ')));
});

test('rejects extra permissions, wrong owner or app, multiple, all-repo, or suspended installations before token creation', async () => {
  const cases = [
    { appInfo: { ...app, permissions: { ...permissions, contents: 'write' } } },
    { appInfo: { ...app, owner: { login: 'Someone-Else' } } },
    { installations: [installation, { ...installation, id: 24 }] },
    { installations: [{ ...installation, app_id: 99 }] },
    { installations: [{ ...installation, account: { login: 'Someone-Else' } }] },
    { installations: [{ ...installation, repository_selection: 'all' }] },
    { installations: [{ ...installation, suspended_at: '2026-12-01T00:00:00Z' }] },
    { installations: [{ ...installation, permissions: { ...permissions, contents: 'read' } }] },
  ];
  for (const options of cases) {
    const { calls, request } = fixture(options);
    await assert.rejects(verifyInstallation('Iv1.fixture', pkcs8Pem, { request }));
    assert.ok(calls.every(call => call.startsWith('GET ')));
  }
});

test('rejects extra or mismatched repositories and still revokes the temporary token', async () => {
  const extraRepo = fixture({ repositories: [fittee, { id: 99, full_name: 'Flo-Ari/other' }] });
  await assert.rejects(
    verifyInstallation('Iv1.fixture', pkcs8Pem, { request: extraRepo.request }),
    /select only Flo-Ari\/fittee/,
  );
  assert.equal(extraRepo.calls.at(-1), 'DELETE /installation/token');

  const wrongCount = fixture({ totalCount: 2, repositories: [fittee] });
  await assert.rejects(
    verifyInstallation('Iv1.fixture', pkcs8Pem, { request: wrongCount.request }),
    /select only Flo-Ari\/fittee/,
  );
  assert.equal(wrongCount.calls.at(-1), 'DELETE /installation/token');
});

test('rejects invalid issuer or malformed key input without leaking secrets', async () => {
  const sentinel = 'SECRET_VALUE_MUST_NOT_LEAK';
  await assert.rejects(verifyInstallation('bad issuer!', pkcs8Pem), /Invalid GitHub App ID or Client ID/);
  await assert.rejects(
    verifyInstallation('Iv1.fixture', sentinel),
    error => !error.message.includes(sentinel) && /Cannot load the RSA private key/.test(error.message),
  );
  await assert.rejects(
    verifyInstallation('Iv1.fixture', JSON.stringify({ GITHUB_APP_PRIVATE_KEY: sentinel })),
    error => !error.message.includes(sentinel) && /Cannot load the RSA private key/.test(error.message),
  );
  await assert.rejects(verifyInstallation('Iv1.fixture', pkcs8Pem, { expectedInstallationId: 'abc' }), /Invalid expected GitHub installation ID/);
});
