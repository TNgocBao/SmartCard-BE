import test from 'node:test';
import assert from 'node:assert/strict';
import { agent } from '../src/web/localCardAgent.js';
import { api } from '../src/web/api.js';

test('card identity rejects a transport different from the selected reader', async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ transport: 'SIMULATOR', cardIdentifier: 'ABC' }), { status: 200 });
  try {
    assert.equal((await agent.identity('SIMULATOR')).cardIdentifier, 'ABC');
    await assert.rejects(agent.identity('PCSC'), error => error.code === 'CARD_TRANSPORT_MISMATCH');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('card profile rejects a malformed successful agent response', async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => new Response('<html>Unavailable</html>', { status: 200 });
  try {
    await assert.rejects(agent.profile(), error => error.code === 'CARD_AGENT_ERROR');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('card requests include the logged-in session and selected card, while login omits the bearer', async () => {
  const originalFetch = globalThis.fetch;
  const calls = [];
  api.tokens = { accessToken: 'test-access', refreshToken: 'test-refresh' };
  agent.select('00112233445566778899AABBCCDDEEFF');
  globalThis.fetch = async (url, options) => {
    calls.push({ url, options });
    return new Response(JSON.stringify({ status: 'OK' }), { status: 200 });
  };
  try {
    await agent.profile();
    const profile = calls.find(call => call.url.endsWith('/card/profile'));
    assert.equal(profile.options.headers.Authorization, 'Bearer test-access');
    assert.equal(profile.options.headers['X-KMA-Card-Id'], '00112233445566778899AABBCCDDEEFF');
    await agent.login('member', '123456');
    const login = calls.find(call => call.url.endsWith('/card/login'));
    assert.equal(login.options.headers.Authorization, undefined);
  } finally {
    globalThis.fetch = originalFetch;
    api.clear();
    agent.select(null);
  }
});
