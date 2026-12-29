import { readFile } from 'node:fs/promises';
import { importPKCS8, SignJWT } from 'jose';

const repository = 'Flo-Ari/fittee';
const repositoryId = 1512732986;

async function request(path, credential, method = 'GET', body) {
  const response = await fetch(`https://api.github.com${path}`, {
    method,
    redirect: 'error',
    signal: AbortSignal.timeout(10_000),
    headers: {
      Authorization: `Bearer ${credential}`,
      Accept: 'application/vnd.github+json',
      'Content-Type': 'application/json',
      'User-Agent': 'Fittee-feedback-installation-check',
      'X-GitHub-Api-Version': '2026-03-10',
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok) throw new Error(`GitHub returned HTTP ${response.status} for ${method} ${path}`);
  return response.status === 204 ? null : response.json();
}

async function verify() {
  const secretFile = process.argv[2];
  const { GITHUB_APP_CLIENT_ID: clientId, GITHUB_INSTALLATION_ID: installationId } = process.env;
  if (!secretFile || !/^[A-Za-z0-9._-]+$/.test(clientId ?? '') || !/^[1-9]\d*$/.test(installationId ?? '')) {
    throw new Error('Supply the protected secrets file, GITHUB_APP_CLIENT_ID and GITHUB_INSTALLATION_ID.');
  }
  let key;
  try {
    const secrets = JSON.parse(await readFile(secretFile, 'utf8'));
    if (!secrets.GITHUB_APP_CLIENT_SECRET) throw new Error();
    key = await importPKCS8(secrets.GITHUB_APP_PRIVATE_KEY, 'RS256');
  } catch {
    throw new Error('Cannot load the GitHub App credentials from the protected secrets file.');
  }
  const now = Math.floor(Date.now() / 1000);
  const jwt = await new SignJWT({}).setProtectedHeader({ alg: 'RS256' }).setIssuer(clientId)
    .setIssuedAt(now - 30).setExpirationTime(now + 300).sign(key);
  const app = await request('/app', jwt);
  const { metadata, issues, ...other } = app.permissions ?? {};
  if (app.owner?.login !== 'Flo-Ari' || metadata !== 'read' || issues !== 'write' || Object.keys(other).length) {
    throw new Error('The GitHub App must belong to Flo-Ari and have only Issues write and Metadata read.');
  }
  const installs = await request('/app/installations?per_page=2', jwt);
  const [installation] = installs;
  if (installs.length !== 1 || String(installation.id) !== installationId || installation.app_id !== app.id
      || installation.account?.login !== 'Flo-Ari' || installation.repository_selection !== 'selected'
      || installation.suspended_at !== null) {
    throw new Error('Expected one active, selected-repositories installation on Flo-Ari.');
  }
  const { metadata: installedMetadata, issues: installedIssues, ...installedOther } = installation.permissions ?? {};
  if (installedMetadata !== 'read' || installedIssues !== 'write' || Object.keys(installedOther).length) {
    throw new Error('The installed permissions must be Issues write and Metadata read.');
  }
  const { token } = await request(`/app/installations/${installationId}/access_tokens`, jwt, 'POST', {
    permissions: { metadata: 'read' },
  });
  try {
    const { total_count, repositories } = await request('/installation/repositories?per_page=2', token);
    if (total_count !== 1 || repositories[0]?.id !== repositoryId || repositories[0]?.full_name !== repository) {
      throw new Error(`The installation must select only ${repository}.`);
    }
  } finally {
    await request('/installation/token', token, 'DELETE');
  }
  console.log(`Verified GitHub App installation scope: ${repository} (Issues write, Metadata read).`);
}

try {
  await verify();
} catch (error) {
  // Never log response bodies, credentials, or the secret file contents.
  console.error(error.message);
  process.exitCode = 1;
}
