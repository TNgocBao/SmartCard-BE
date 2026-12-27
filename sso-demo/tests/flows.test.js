import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { once } from 'node:events';
import { createHash, generateKeyPairSync, randomUUID, sign } from 'node:crypto';
import { createDemo } from '../server.js';
import { challenge } from '../oidc.js';

const pairs = ['first', 'second'].map((kid) => {
  const pair = generateKeyPairSync('rsa', { modulusLength: 2048 });
  return { ...pair, jwk: { ...pair.publicKey.export({ format: 'jwk' }), kid, use: 'sig', alg: 'RS256' } };
});
function send(server, path, jar = new Map(), options = {}) {
  return new Promise((resolve, reject) => {
    const request = http.request(
      {
        hostname: '127.0.0.1',
        port: server.address().port,
        path,
        method: options.method || 'GET',
        headers: {
          Host: options.host || 'localhost:3001',
          Cookie: [...jar].map(([name, value]) => `${name}=${value}`).join('; '),
          ...options.headers,
        },
      },
      (response) => {
        const chunks = [];
        response.on('data', (data) => chunks.push(data));
        response.on('end', () => {
          for (const value of response.headers['set-cookie'] || []) {
            const pair = value.split(';', 1)[0],
              split = pair.indexOf('=');
            if (value.includes('Max-Age=0')) jar.delete(pair.slice(0, split));
            else jar.set(pair.slice(0, split), pair.slice(split + 1));
          }
          resolve({
            status: response.statusCode,
            headers: response.headers,
            text: Buffer.concat(chunks).toString(),
          });
        });
      },
    );
    request.on('error', reject);
    request.end(options.body);
  });
}
async function fixture() {
  const state = {
    activeKey: 0,
    badJwks: false,
    failRefresh: false,
    failLogout: false,
    centralActive: true,
    tokenCalls: 0,
    refreshCalls: 0,
    wrongSubject: false,
  };
  const codes = new Map();
  let issuer;
  const provider = http.createServer(async (req, res) => {
    const url = new URL(req.url, issuer);
    const json = (status, body) => {
      res.writeHead(status, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify(body));
    };
    if (url.pathname === '/.well-known/openid-configuration')
      return json(200, {
        issuer,
        authorization_endpoint: issuer + '/oauth2/authorize',
        token_endpoint: issuer + '/oauth2/token',
        userinfo_endpoint: issuer + '/oauth2/userinfo',
        jwks_uri: issuer + '/oauth2/jwks',
        end_session_endpoint: issuer + '/oauth2/logout',
      });
    if (url.pathname === '/oauth2/jwks')
      return json(200, state.badJwks ? { keys: null } : { keys: [pairs[state.activeKey].jwk] });
    if (url.pathname === '/oauth2/authorize') {
      if (!state.centralActive) {
        res.writeHead(302, { Location: '/login' });
        return res.end();
      }
      const code = randomUUID();
      codes.set(code, {
        challenge: url.searchParams.get('code_challenge'),
        nonce: url.searchParams.get('nonce'),
      });
      const callback = new URL(url.searchParams.get('redirect_uri'));
      callback.search = new URLSearchParams({ code, state: url.searchParams.get('state') });
      res.writeHead(302, { Location: callback.toString() });
      return res.end();
    }
    if (url.pathname === '/oauth2/token') {
      state.tokenCalls++;
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      const form = new URLSearchParams(Buffer.concat(chunks).toString());
      let nonce;
      if (form.get('grant_type') === 'refresh_token') {
        state.refreshCalls++;
        if (state.failRefresh) return json(503, { error: 'temporarily_unavailable' });
      } else {
        const record = codes.get(form.get('code'));
        if (!record || record.challenge !== challenge(form.get('code_verifier')))
          return json(400, { error: 'invalid_grant' });
        codes.delete(form.get('code'));
        nonce = record.nonce;
      }
      const access = randomUUID(),
        now = Math.floor(Date.now() / 1000),
        pair = pairs[state.activeKey];
      const claims = {
        iss: issuer,
        sub: 'test-member',
        aud: 'sso-demo',
        token_use: 'id',
        iat: now,
        nbf: now,
        exp: now + 300,
        nonce,
        at_hash: createHash('sha256').update(access).digest().subarray(0, 16).toString('base64url'),
      };
      const unsigned = [
        Buffer.from(JSON.stringify({ alg: 'RS256', kid: pair.jwk.kid })).toString('base64url'),
        Buffer.from(JSON.stringify(claims)).toString('base64url'),
      ].join('.');
      return json(200, {
        access_token: access,
        id_token:
          unsigned + '.' + sign('RSA-SHA256', Buffer.from(unsigned), pair.privateKey).toString('base64url'),
        refresh_token: randomUUID(),
        expires_in: 300,
        token_type: 'Bearer',
      });
    }
    if (url.pathname === '/oauth2/userinfo')
      return state.centralActive
        ? json(200, { sub: state.wrongSubject ? 'other-member' : 'test-member', name: 'Test member' })
        : json(401, { error: 'invalid_token' });
    if (url.pathname === '/oauth2/logout') {
      if (state.failLogout) return json(503, { error: 'temporarily_unavailable' });
      state.centralActive = false;
      const next = new URL(url.searchParams.get('post_logout_redirect_uri'));
      next.search = new URLSearchParams({ state: url.searchParams.get('state') });
      res.writeHead(302, { Location: next.toString() });
      return res.end();
    }
    json(404, {});
  });
  provider.listen(0, '127.0.0.1');
  await once(provider, 'listening');
  issuer = `http://127.0.0.1:${provider.address().port}`;
  const app = createDemo({ issuer, origin: 'http://localhost:3001' });
  app.listen(0, '127.0.0.1');
  await once(app, 'listening');
  const jar = new Map();
  const request = (path, options) => send(app, path, jar, options);
  const providerRequest = (url) => {
    const parsed = new URL(url);
    return send(provider, parsed.pathname + parsed.search, new Map(), { host: parsed.host });
  };
  const begin = async () => {
    const login = await request('/login');
    assert.equal(login.status, 302);
    const authorized = await providerRequest(login.headers.location);
    assert.equal(authorized.status, 302);
    const callback = new URL(authorized.headers.location);
    return callback.pathname + callback.search;
  };
  const login = async () => {
    const response = await request(await begin());
    assert.equal(response.headers.location, '/workspace');
    return JSON.parse((await request('/api/me')).text);
  };
  const logout = async () => {
    const profile = JSON.parse((await request('/api/me')).text);
    return request('/logout-all', {
      method: 'POST',
      headers: { Origin: 'http://localhost:3001', 'X-CSRF-Token': profile.csrf },
    });
  };
  return {
    state,
    app,
    jar,
    request,
    begin,
    login,
    logout,
    providerRequest,
    close: async () => {
      for (const server of [app, provider]) {
        server.closeAllConnections();
        await new Promise((resolve) => server.close(resolve));
      }
    },
  };
}

test('two tabs can complete independent login flows in either order', async () => {
  const f = await fixture();
  try {
    const first = await f.begin(),
      second = await f.begin();
    assert.equal((await f.request(first)).headers.location, '/workspace');
    assert.equal((await f.request(second)).headers.location, '/workspace');
    const me = JSON.parse((await f.request('/api/me')).text);
    assert.equal(me.authenticated, true);
    assert.equal(me.access_token, undefined);
    assert.equal(me.refresh_token, undefined);
  } finally {
    await f.close();
  }
});
test('callback from another browser cannot consume a pending login', async () => {
  const f = await fixture();
  try {
    const callback = await f.begin();
    assert.equal((await send(f.app, callback)).headers.location, '/?error=LOGIN_INVALID');
    assert.equal(f.state.tokenCalls, 0);
    assert.equal((await f.request(callback)).headers.location, '/workspace');
    assert.equal((await f.request(callback)).headers.location, '/?error=LOGIN_INVALID');
  } finally {
    await f.close();
  }
});
test('expired login flow is rejected before exchanging its code', async (t) => {
  t.mock.timers.enable({ apis: ['Date'], now: Date.now() });
  const f = await fixture();
  try {
    const callback = await f.begin();
    t.mock.timers.setTime(Date.now() + 301000);
    assert.equal((await f.request(callback)).headers.location, '/?error=LOGIN_INVALID');
    assert.equal(f.state.tokenCalls, 0);
  } finally {
    await f.close();
  }
});
test('malformed JWKS during rotation does not poison the cached key set', async () => {
  const f = await fixture();
  try {
    await f.login();
    f.state.activeKey = 1;
    f.state.badJwks = true;
    assert.equal((await f.request(await f.begin())).headers.location, '/?error=IDP_UNAVAILABLE');
    f.state.badJwks = false;
    assert.equal((await f.login()).authenticated, true);
  } finally {
    await f.close();
  }
});
test('parallel profile requests renew one real HTTP token exchange', async (t) => {
  t.mock.timers.enable({ apis: ['Date'], now: Date.now() });
  const f = await fixture();
  try {
    await f.login();
    t.mock.timers.setTime(Date.now() + 290000);
    const responses = await Promise.all(Array.from({ length: 8 }, () => f.request('/api/me')));
    assert.ok(responses.every((response) => JSON.parse(response.text).authenticated));
    assert.equal(f.state.refreshCalls, 1);
  } finally {
    await f.close();
  }
});
test('uncertain refresh ends the RP session without retrying a possibly consumed token', async (t) => {
  t.mock.timers.enable({ apis: ['Date'], now: Date.now() });
  const f = await fixture();
  try {
    await f.login();
    f.state.failRefresh = true;
    t.mock.timers.setTime(Date.now() + 290000);
    const profile = JSON.parse((await f.request('/api/me')).text);
    assert.equal(profile.authenticated, false);
    assert.equal(profile.error, 'SESSION_UNCERTAIN');
    assert.equal(JSON.parse((await f.request('/api/me')).text).authenticated, false);
    assert.equal(f.state.refreshCalls, 1);
  } finally {
    await f.close();
  }
});
test('failed central logout preserves the local session so the user can retry', async () => {
  const f = await fixture();
  try {
    await f.login();
    f.state.failLogout = true;
    const first = JSON.parse((await f.logout()).text);
    assert.equal((await f.providerRequest(first.redirect)).status, 503);
    assert.equal(JSON.parse((await f.request('/api/me')).text).authenticated, true);
    f.state.failLogout = false;
    const retry = JSON.parse((await f.logout()).text),
      result = await f.providerRequest(retry.redirect);
    const callback = new URL(result.headers.location);
    assert.equal(
      (await f.request(callback.pathname + callback.search + '&state=duplicate')).headers.location,
      '/?error=LOGIN_INVALID',
    );
    assert.equal((await f.request(callback.pathname + callback.search)).headers.location, '/');
    assert.equal(JSON.parse((await f.request('/api/me')).text).authenticated, false);
  } finally {
    await f.close();
  }
});
test('central revocation and a mismatched userinfo subject both clear the RP session', async () => {
  const f = await fixture();
  try {
    await f.login();
    f.state.centralActive = false;
    assert.equal(JSON.parse((await f.request('/api/me')).text).authenticated, false);
    f.state.centralActive = true;
    await f.login();
    f.state.wrongSubject = true;
    assert.equal(JSON.parse((await f.request('/api/me')).text).error, 'SESSION_ENDED');
  } finally {
    await f.close();
  }
});

test('workspace requires an RP session and successful SSO opens a separate page', async () => {
  const f = await fixture();
  try {
    assert.equal((await f.request('/workspace')).headers.location, '/');
    assert.equal((await f.request('/workspace.html')).status, 404);
    const landing = await f.request('/');
    assert.equal(landing.status, 200);
    assert.ok(landing.text.includes('data-page="login"'));
    assert.ok(!landing.text.includes('id="member"'));
    await f.login();
    const workspace = await f.request('/workspace');
    assert.equal(workspace.status, 200);
    assert.equal(workspace.headers['cache-control'], 'no-store');
    assert.ok(workspace.text.includes('data-page="workspace"'));
    assert.ok(workspace.text.includes('Kênh giao dịch'));
    assert.ok(!workspace.text.includes('href="/login"'));
  } finally {
    await f.close();
  }
});

test('local logout removes access to the workspace', async () => {
  const f = await fixture();
  try {
    const me = await f.login();
    const response = await f.request('/logout', {
      method: 'POST',
      headers: { Origin: 'http://localhost:3001', 'X-CSRF-Token': me.csrf },
    });
    assert.equal(response.status, 200);
    assert.equal((await f.request('/workspace')).headers.location, '/');
  } finally {
    await f.close();
  }
});
