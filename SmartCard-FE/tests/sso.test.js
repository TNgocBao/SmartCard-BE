import test from 'node:test';
import assert from 'node:assert/strict';
import { authorizationReturn } from '../src/web/sso.js';
import { ApiClient } from '../src/web/api.js';

test('login resumes only a local authorization endpoint', () => {
  const origin = 'http://localhost:8787';
  assert.equal(
    authorizationReturn(
      '?return_to=' + encodeURIComponent('/oauth2/authorize?client_id=demo&state=abc'),
      origin,
    ),
    '/oauth2/authorize?client_id=demo&state=abc',
  );
  for (const target of [
    'https://other.example/',
    '//other.example/oauth2/authorize?x=1',
    '/oauth2/authorize-extra?x=1',
    '/api/v1/me',
    '/oauth2/authorize?x=1#fragment',
    '/oauth2/authorize',
  ])
    assert.equal(authorizationReturn('?return_to=' + encodeURIComponent(target), origin), null);
  assert.equal(
    authorizationReturn('?return_to=/oauth2/authorize?a=1&return_to=/oauth2/authorize?a=2', origin),
    null,
  );
});
test('API login allows the IdP HttpOnly cookie while tokens stay in memory', async () => {
  let sent;
  const api = new ApiClient(async (_, options) => {
    sent = options;
    return Response.json({ accessToken: 'access', refreshToken: 'refresh' });
  });
  await api.call('POST', '/api/v1/auth/password', { username: 'member', password: 'fixture-only' });
  assert.equal(sent.credentials, 'same-origin');
  assert.equal(sent.headers.Authorization, undefined);
});
