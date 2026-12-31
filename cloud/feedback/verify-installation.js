import { createPrivateKey } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';
import { SignJWT } from 'jose';

const owner = 'Flo-Ari';
const repository = 'Flo-Ari/fittee';
const repositoryId = 1512732986;

function hasOnlyFeedbackPermissions(permissions) {
  return permissions?.issues === 'write'
    && permissions.metadata === 'read'
    && Object.keys(permissions).length === 2;
}

function loadPrivateKey(keyInput) {
  try {
    const raw = (Buffer.isBuffer(keyInput) ? keyInput.toString('utf8') : String(keyInput)).trim();
    if (!raw) throw new Error('empty');
    let pem = raw;
    if (raw.startsWith('{')) {
      const secrets = JSON.parse(raw);
      if (!secrets || typeof secrets.GITHUB_APP_PRIVATE_KEY !== 'string' || !secrets.GITHUB_APP_PRIVATE_KEY.trim()) {
        throw new Error('missing key');
      }
      pem = secrets.GITHUB_APP_PRIVATE_KEY;
    }
    const key = createPrivateKey(pem);
    if (key.asymmetricKeyType !== 'rsa') throw new Error('not rsa');
    return key;
  } catch {
    throw new Error('Cannot load the RSA private key from the supplied credential input.');
  }
}

export async function verifyInstallation(issuer, keyInput, { expectedInstallationId, request = fetch } = {}) {
  if (typeof issuer !== 'string' || !/^[A-Za-z0-9._-]+$/.test(issuer)) {
    throw new Error('Invalid GitHub App ID or Client ID.');
  }
  const hasExpectedInstallationId = expectedInstallationId !== undefined && expectedInstallationId !== '';
  if (hasExpectedInstallationId && !/^[1-9]\d*$/.test(String(expectedInstallationId))) {
    throw new Error('Invalid expected GitHub installation ID.');
  }
  const key = loadPrivateKey(keyInput);
  const now = Math.floor(Date.now() / 1000);
  const jwt = await new SignJWT({})
    .setProtectedHeader({ alg: 'RS256' })
    .setIssuer(issuer)
    .setIssuedAt(now - 60)
    .setExpirationTime(now + 300)
    .sign(key);

  async function github(path, { token = jwt, method = 'GET', payload, status = 200 } = {}) {
    const response = await request(`https://api.github.com${path}`, {
      method,
      redirect: 'error',
      signal: AbortSignal.timeout(10_000),
      headers: {
        Accept: 'application/vnd.github+json',
        Authorization: `Bearer ${token}`,
        'Content-Type': 'application/json',
        'User-Agent': 'Fittee-feedback-installation-check',
        'X-GitHub-Api-Version': '2026-03-10',
      },
      body: payload === undefined ? undefined : JSON.stringify(payload),
    });
    if (response.status !== status) {
      throw new Error(`GitHub returned HTTP ${response.status} for ${method} ${path}`);
    }
    return status === 204 ? undefined : response.json();
  }

  const app = await github('/app');
  if (!Number.isSafeInteger(app.id) || app.id < 1
      || (String(app.id) !== issuer && app.client_id !== issuer)
      || app.owner?.login !== owner
      || !hasOnlyFeedbackPermissions(app.permissions)) {
    throw new Error('The GitHub App must belong to Flo-Ari and have only Issues write and Metadata read.');
  }
  const installs = await github('/app/installations?per_page=2');
  if (!Array.isArray(installs) || installs.length !== 1) {
    throw new Error('Expected one active, selected-repositories installation on Flo-Ari.');
  }
  const [installation] = installs;
  if (!Number.isSafeInteger(installation.id) || installation.id < 1
      || installation.app_id !== app.id
      || installation.account?.login !== owner
      || installation.repository_selection !== 'selected'
      || installation.suspended_at
      || !hasOnlyFeedbackPermissions(installation.permissions)) {
    throw new Error('Expected one active, selected-repositories installation on Flo-Ari.');
  }
  if (hasExpectedInstallationId && String(installation.id) !== String(expectedInstallationId)) {
    throw new Error('The active installation ID does not match GITHUB_INSTALLATION_ID.');
  }
  // No repository filter here: verify the full installation scope with a read-only token.
  const { token } = await github(`/app/installations/${installation.id}/access_tokens`, {
    method: 'POST',
    payload: { permissions: { metadata: 'read' } },
    status: 201,
  });
  if (typeof token !== 'string' || !token.startsWith('ghs_')) {
    throw new Error('Invalid verification token.');
  }
  try {
    const result = await github('/installation/repositories?per_page=2', { token });
    if (result.total_count !== 1 || result.repositories?.length !== 1
        || result.repositories[0]?.id !== repositoryId
        || result.repositories[0]?.full_name !== repository) {
      throw new Error(`The installation must select only ${repository}.`);
    }
  } finally {
    await github('/installation/token', { token, method: 'DELETE', status: 204 });
  }
  return { appId: app.id, clientId: app.client_id ?? null, installationId: installation.id };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    const args = process.argv.slice(2);
    let issuer;
    let keyFile;
    if (args.length === 2) {
      [issuer, keyFile] = args;
    } else if (args.length === 1) {
      [keyFile] = args;
      issuer = process.env.GITHUB_APP_ID || process.env.GITHUB_APP_CLIENT_ID;
    } else {
      throw new Error('Usage: node verify-installation.js [public-app-id-or-client-id] <private-key-or-secrets-file>');
    }
    const { appId, installationId } = await verifyInstallation(issuer, await readFile(keyFile), {
      expectedInstallationId: process.env.GITHUB_INSTALLATION_ID,
    });
    process.stdout.write(
      `Verified GitHub App installation scope: ${repository} (Issues write, Metadata read). App ID: ${appId}, Installation ID: ${installationId}\n`,
    );
  } catch (error) {
    // Never log response bodies, credentials, or the secret file contents.
    process.stderr.write(`${error.message}\n`);
    process.exitCode = 1;
  }
}
