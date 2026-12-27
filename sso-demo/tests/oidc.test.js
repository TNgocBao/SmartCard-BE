import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, sign } from 'node:crypto';
import { once } from 'node:events';
import http from 'node:http';
import { baseUrl, challenge, jsonResponse, random, renewSession, verifyIdToken } from '../oidc.js';
import { createDemo } from '../server.js';

const pair = generateKeyPairSync('rsa', { modulusLength: 2048 });
const key = { ...pair.publicKey.export({ format: 'jwk' }), kid: 'test-key', use: 'sig', alg: 'RS256' };
const accessToken = 'test-access';
const options = {
  issuer: 'http://localhost:8787',
  clientId: 'sso-demo',
  nonce: 'test-nonce',
  accessToken,
  now: 2000000000,
  keys: [key],
};
function jwt(overrides = {}, header = {}) {
  const claims = {
    iss: options.issuer,
    sub: 'account-1',
    aud: 'sso-demo',
    iat: options.now - 10,
    nbf: options.now - 10,
    exp: options.now + 100,
    nonce: options.nonce,
    token_use: 'id',
    at_hash: createHash('sha256').update(accessToken).digest().subarray(0, 16).toString('base64url'),
    ...overrides,
  };
  const encoded = [
    Buffer.from(JSON.stringify({ alg: 'RS256', kid: 'test-key', ...header })).toString('base64url'),
    Buffer.from(JSON.stringify(claims)).toString('base64url'),
  ].join('.');
  return `${encoded}.${sign('RSA-SHA256', Buffer.from(encoded), pair.privateKey).toString('base64url')}`;
}

test('verifies a signed ID token and exact identity binding', () => {
  assert.equal(verifyIdToken(jwt(), options).sub, 'account-1');
});
for (const [name, claims, header] of [
  ['wrong issuer', { iss: 'https://other.example' }],
  ['wrong audience', { aud: 'another-client' }],
  ['missing audience', { aud: null }],
  ['multiple audiences without azp', { aud: ['sso-demo', 'other'] }],
  ['expired token', { exp: options.now - 60 }],
  ['future not-before', { nbf: options.now + 100 }],
  ['future issued-at', { iat: options.now + 100 }],
  ['wrong nonce', { nonce: 'different' }],
  ['missing nonce', { nonce: undefined }],
  ['access token used as ID token', { token_use: 'access' }],
  ['wrong access-token hash', { at_hash: 'wrong' }],
  ['missing subject', { sub: '' }],
  ['non-RS256 algorithm', {}, { alg: 'HS256' }],
  ['unsigned algorithm', {}, { alg: 'none' }],
  ['unknown kid', {}, { kid: 'not-in-jwks' }],
])
  test(`rejects ${name}`, () =>
    assert.throws(() => verifyIdToken(jwt(claims, header), options), /INVALID_ID_TOKEN/));

test('rejects an invalid RSA signature', () => {
  const parts = jwt().split('.');
  parts[2] = Buffer.alloc(256, 1).toString('base64url');
  assert.throws(() => verifyIdToken(parts.join('.'), options), /INVALID_ID_TOKEN/);
});
test('refuses duplicate matching signing keys', () => {
  assert.throws(() => verifyIdToken(jwt(), { ...options, keys: [key, key] }), /INVALID_ID_TOKEN/);
});
test('checks at_hash even on refresh, where nonce is absent', () => {
  assert.equal(verifyIdToken(jwt({ nonce: undefined }), { ...options, nonce: undefined }).sub, 'account-1');
});
test('PKCE S256 matches RFC 7636 example', () => {
  assert.equal(
    challenge('dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk'),
    'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM',
  );
  assert.match(random(), /^[A-Za-z0-9_-]{43}$/);
});
test('only explicit HTTPS or local lab endpoints are accepted', () => {
  assert.equal(baseUrl('https://idp.example/'), 'https://idp.example');
  assert.equal(baseUrl('http://localhost:8787'), 'http://localhost:8787');
  assert.equal(baseUrl('http://backend:8080', true), 'http://backend:8080');
  for (const value of [
    'http://remote.example',
    'https://user:secret@idp.example',
    'https://idp.example/?q=x',
    'https://idp.example/#x',
    'https://idp.example/path',
  ])
    assert.throws(() => baseUrl(value), /INVALID_SSO_CONFIG/);
});
test('upstream JSON is bounded and protocol errors do not leak server text', async () => {
  await assert.rejects(jsonResponse(new Response('x'.repeat(65537))), /IDP_UNAVAILABLE/);
  await assert.rejects(
    jsonResponse(Response.json({ error_description: 'private-detail' }, { status: 400 })),
    /SESSION_ENDED/,
  );
});

test('simultaneous profile requests share one refresh operation', async () => {
  const session = { expires: 0, refresh_token: 'old-refresh', subject: 'account-1' };
  let calls = 0;
  const exchange = async (form) => {
    calls++;
    assert.equal(form.refresh_token, 'old-refresh');
    await new Promise((resolve) => setImmediate(resolve));
    return {
      id_token: jwt({ nonce: undefined }),
      access_token: accessToken,
      refresh_token: 'new-refresh',
      expires_in: 300,
    };
  };
  const validate = async (result) => verifyIdToken(result.id_token, { ...options, nonce: undefined });
  await Promise.all(Array.from({ length: 10 }, () => renewSession(session, exchange, validate)));
  assert.equal(calls, 1);
  assert.equal(session.refresh_token, 'new-refresh');
  assert.equal(session.refreshing, undefined);
});

function request(server, target, { method = 'GET', headers = {} } = {}) {
  return new Promise((resolve, reject) => {
    const req = http.request(
      {
        host: '127.0.0.1',
        port: server.address().port,
        path: target,
        method,
        headers: { Host: 'localhost:3001', ...headers },
      },
      (response) => {
        const chunks = [];
        response.on('data', (data) => chunks.push(data));
        response.on('end', () =>
          resolve({
            status: response.statusCode,
            headers: response.headers,
            body: Buffer.concat(chunks).toString(),
          }),
        );
      },
    );
    req.on('error', reject);
    req.end();
  });
}
test('demo uses its own session, safe callbacks and fixed routes', async () => {
  const server = createDemo();
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  try {
    const guest = await request(server, '/api/me');
    assert.deepEqual(JSON.parse(guest.body), {
      authenticated: false,
      clientId: 'sso-demo',
      issuer: 'http://localhost:8787',
    });
    assert.equal(guest.headers['cache-control'], 'no-store');
    assert.equal((await request(server, '/', { headers: { Host: 'untrusted.example' } })).status, 403);
    assert.equal(
      (await request(server, '/auth/callback?code=arbitrary&state=unknown')).headers.location,
      '/?error=LOGIN_INVALID',
    );
    assert.equal(
      (await request(server, '/logout', { method: 'POST', headers: { Origin: 'https://untrusted.example' } }))
        .status,
      403,
    );
    assert.equal((await request(server, '/logout-all', { method: 'POST' })).status, 403);
    assert.equal((await request(server, '/unknown')).status, 404);
    assert.ok((await request(server, '/')).body.includes('Đăng nhập qua SmartCard'));
  } finally {
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
  }
});
