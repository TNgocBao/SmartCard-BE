import assert from 'node:assert/strict';
import { mkdir, writeFile } from 'node:fs/promises';
import { setTimeout as delay } from 'node:timers/promises';

// Only for the disposable SsoDemoSmokeServer fixture, never for user accounts.
const idp = 'http://localhost:8788';
const first = 'http://localhost:3001';
const second = 'http://localhost:3002';
const jar = new Map(),
  cases = [];
const report = new URL('../../SmartCard-BE/target/sso-live-results.json', import.meta.url);
const waitRefresh = process.argv.includes('--wait-refresh');
let realRefreshVerified = false;
async function save() {
  await mkdir(new URL('./', report), { recursive: true });
  await writeFile(
    report,
    JSON.stringify(
      {
        runtime: 'Actual HTTP: Spring Boot + isolated H2 + Java bridge + two Node RP instances',
        recordedAt: new Date().toISOString(),
        total: cases.length,
        realRefreshVerified,
        cases,
      },
      null,
      2,
    ),
  );
}
async function check(name, action) {
  try {
    await action();
    cases.push({ name, passed: true });
    console.log('PASS ' + name);
  } catch (error) {
    cases.push({ name, passed: false, error: error.message });
    throw error;
  } finally {
    await save();
  }
}
async function request(url, options = {}) {
  const target = new URL(url);
  assert.ok(
    [idp, first, second].includes(target.origin),
    'Only disposable loopback fixture endpoints are allowed',
  );
  const headers = {
    Cookie: [...jar].map(([name, value]) => `${name}=${value}`).join('; '),
    ...options.headers,
  };
  const response = await fetch(url, {
    ...options,
    headers,
    redirect: 'manual',
    signal: AbortSignal.timeout(15000),
  });
  const setCookies = response.headers.getSetCookie();
  for (const value of setCookies) {
    const pair = value.split(';', 1)[0],
      split = pair.indexOf('=');
    if (/Max-Age=0\b/.test(value)) jar.delete(pair.slice(0, split));
    else jar.set(pair.slice(0, split), pair.slice(split + 1));
  }
  const text = await response.text();
  let body;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = null;
  }
  return { status: response.status, location: response.headers.get('location'), setCookies, text, body };
}
async function password() {
  const response = await request(idp + '/api/v1/auth/password', {
    method: 'POST',
    headers: { Origin: idp, 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'demo.sso', password: 'Demo-only-password-2026' }),
  });
  assert.equal(response.status, 200);
  assert.ok(response.body.accessToken);
  assert.equal(response.body.ssoToken, undefined);
  assert.ok(response.setCookies.some((value) => value.startsWith('kma_sso=') && value.includes('HttpOnly')));
  return response.body.accessToken;
}
async function begin(app) {
  const response = await request(app + '/login');
  assert.equal(response.status, 302);
  assert.equal(new URL(response.location).origin, idp);
  return request(response.location);
}
async function finish(app, authorized) {
  assert.equal(authorized.status, 302);
  assert.equal(new URL(authorized.location).origin, app);
  const callback = await request(authorized.location);
  assert.equal(callback.status, 302);
  assert.equal(callback.location, '/workspace');
  const profile = await request(app + '/api/me');
  assert.equal(profile.body.authenticated, true);
  assert.equal(profile.body.access_token, undefined);
  assert.equal(profile.body.refresh_token, undefined);
  return profile.body;
}
try {
  await check('RP begins without an authenticated session', async () =>
    assert.equal((await request(first + '/api/me')).body.authenticated, false),
  );
  let initial;
  await check('No central session redirects to the IdP login page', async () => {
    initial = await begin(first);
    assert.equal(initial.status, 302);
    assert.equal(new URL(initial.location, idp).pathname, '/login');
    assert.equal((await request(new URL(initial.location, idp))).status, 200);
  });
  let apiToken;
  await check('IdP password login sets an HttpOnly SSO cookie without exposing it in JSON', async () => {
    apiToken = await password();
  });
  let profileA, originalCallback;
  await check('Authorization resumes and RP validates the code exchange', async () => {
    const next = new URL(initial.location, idp).searchParams.get('return_to');
    assert.ok(next.startsWith('/oauth2/authorize?'));
    const authorized = await request(idp + next);
    originalCallback = authorized.location;
    profileA = await finish(first, authorized);
  });
  await check('RP rejects CSRF on logout and preserves the existing session', async () => {
    assert.equal(
      (
        await request(first + '/logout', {
          method: 'POST',
          headers: { Origin: first, 'X-CSRF-Token': 'wrong' },
        })
      ).status,
      403,
    );
    assert.equal((await request(first + '/api/me')).body.authenticated, true);
  });
  await check('Replayed callback is rejected without losing a valid RP session', async () => {
    assert.equal((await request(originalCallback)).location, '/?error=LOGIN_INVALID');
    assert.equal((await request(first + '/api/me')).body.authenticated, true);
  });
  await check('A second independent RP logs in through SSO without a password', async () => {
    const profileB = await finish(second, await begin(second));
    assert.equal(profileB.profile.sub, profileA.profile.sub);
    assert.ok(jar.has('kma_demo_sso-demo') && jar.has('kma_demo_sso-demo-2'));
    assert.equal((await request(first + '/api/me')).body.authenticated, true);
  });
  await check('Local logout retains the central session and allows immediate SSO login', async () => {
    const result = await request(first + '/logout', {
      method: 'POST',
      headers: { Origin: first, 'X-CSRF-Token': profileA.csrf },
    });
    assert.equal(result.status, 200);
    assert.equal((await request(first + '/api/me')).body.authenticated, false);
    profileA = await finish(first, await begin(first));
  });
  await check('Revoking consent ends only the selected application session', async () => {
    const consents = await request(idp + '/api/v1/me/consents', {
      headers: { Authorization: 'Bearer ' + apiToken },
    });
    const entry = consents.body.data.find((row) => row.client_name === 'Cổng dịch vụ KMA');
    assert.ok(entry);
    const revoke = await request(idp + '/api/v1/me/consents/' + entry.application_id, {
      method: 'DELETE',
      headers: { Origin: idp, 'Content-Type': 'application/json', Authorization: 'Bearer ' + apiToken },
    });
    assert.equal(revoke.status, 200);
    assert.equal((await request(first + '/api/me')).body.authenticated, false);
    assert.equal((await request(second + '/api/me')).body.authenticated, true);
    profileA = await finish(first, await begin(first));
  });
  await check('Central logout clears its cookie and invalidates both relying parties', async () => {
    const response = await request(first + '/logout-all', {
      method: 'POST',
      headers: { Origin: first, 'X-CSRF-Token': profileA.csrf },
    });
    assert.equal(response.status, 200);
    const logged = await request(response.body.redirect);
    assert.equal(logged.status, 302);
    assert.equal(jar.has('kma_sso'), false);
    assert.equal((await request(logged.location)).location, '/');
    assert.equal((await request(first + '/api/me')).body.authenticated, false);
    assert.equal((await request(second + '/api/me')).body.authenticated, false);
  });
  await check('Login is required again after central logout', async () => {
    const response = await begin(first);
    assert.equal(new URL(response.location, idp).pathname, '/login');
  });
  if (waitRefresh) {
    await password();
    profileA = await finish(first, await begin(first));
    await finish(second, await begin(second));
    const started = Date.now();
    for (let round = 1; round <= 11; round++) {
      await delay(30000);
      await check(`Real-time session probe ${round}/11`, async () => {
        const profiles = await Promise.all([first, second].map((app) => request(app + '/api/me')));
        assert.ok(
          profiles.every(
            (response) => response.body.authenticated && response.body.profile.sub === profileA.profile.sub,
          ),
        );
      });
    }
    await check(
      'Both RPs remain authenticated after the original five-minute access tokens expired',
      async () => {
        assert.ok(Date.now() - started >= 330000);
        realRefreshVerified = true;
      },
    );
  }
  console.log(`LIVE SSO PASS: ${cases.length} checks; real refresh: ${realRefreshVerified}`);
} catch (error) {
  console.error('LIVE SSO FAILED: ' + error.message);
  process.exitCode = 1;
}
