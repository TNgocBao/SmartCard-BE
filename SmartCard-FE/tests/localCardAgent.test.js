import test from 'node:test';
import assert from 'node:assert/strict';
import { agent } from '../src/web/localCardAgent.js';
import { api } from '../src/web/api.js';

test('card identity rejects a transport different from the selected reader', async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () =>
    new Response(JSON.stringify({ transport: 'SIMULATOR', cardIdentifier: 'ABC' }), { status: 200 });
  try {
    assert.equal((await agent.identity('SIMULATOR')).cardIdentifier, 'ABC');
    await assert.rejects(agent.identity('PCSC'), (error) => error.code === 'CARD_TRANSPORT_MISMATCH');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('card profile rejects a malformed successful agent response', async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => new Response('<html>Unavailable</html>', { status: 200 });
  try {
    await assert.rejects(agent.profile('123456'), (error) => error.code === 'CARD_AGENT_ERROR');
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
    await agent.profile('123456');
    const profile = calls.find((call) => call.url.endsWith('/card/profile'));
    assert.equal(profile.options.method, 'POST');
    assert.deepEqual(JSON.parse(profile.options.body), { pin: '123456' });
    assert.equal(profile.options.headers.Authorization, 'Bearer test-access');
    assert.equal(profile.options.headers['X-KMA-Card-Id'], '00112233445566778899AABBCCDDEEFF');
    await agent.login('member', '123456');
    const login = calls.find((call) => call.url.endsWith('/card/login'));
    assert.equal(login.options.headers.Authorization, undefined);
  } finally {
    globalThis.fetch = originalFetch;
    api.clear();
    agent.select(null);
  }
});

test('portrait transfer parses chunked progress and returns only the committed result', async () => {
  const original = globalThis.fetch;
  const encoder = new TextEncoder();
  globalThis.fetch = async () =>
    new Response(
      new ReadableStream({
        start(controller) {
          for (const text of [
            '{"type":"pro',
            'gress","percent":25}\n{"type":"progress","percent":100}\n',
            '{"type":"result","data":{"provisioned":true,"photoBase64":"JPEG"}}\n',
          ])
            controller.enqueue(encoder.encode(text));
          controller.close();
        },
      }),
      { headers: { 'Content-Type': 'application/x-ndjson' } },
    );
  try {
    const progress = [];
    const result = await agent.provision('test-puk', {}, (n) => progress.push(n));
    assert.deepEqual(progress, [25, 100]);
    assert.equal(result.photoBase64, 'JPEG');
  } finally {
    globalThis.fetch = original;
  }
});

test('portrait transfer rejects incomplete stream and explicit card errors', async () => {
  const original = globalThis.fetch;
  try {
    globalThis.fetch = async () =>
      new Response('{"type":"progress","percent":50}\n', {
        headers: { 'Content-Type': 'application/x-ndjson' },
      });
    await assert.rejects(
      agent.provision('test-puk', {}, () => {}),
      (e) => e.code === 'PHOTO_TRANSFER_INTERRUPTED',
    );
    globalThis.fetch = async () =>
      new Response('{"type":"error","errorCode":"CARD_MEMORY_INSUFFICIENT"}\n', {
        headers: { 'Content-Type': 'application/x-ndjson' },
      });
    await assert.rejects(
      agent.provision('test-puk', {}, () => {}),
      (e) => e.code === 'CARD_MEMORY_INSUFFICIENT',
    );
  } finally {
    globalThis.fetch = original;
  }
});

test('PUK recovery and destructive reset use different endpoints', async () => {
  const original = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url, options) => {
    calls.push({ url, options });
    return new Response(JSON.stringify({ status: 'OK' }), { status: 200 });
  };
  try {
    await agent.recoverPin('recovery-puk', '654321');
    await agent.reset('old-puk', '123456', 'new-puk-2026-ok!');
    assert.ok(calls[0].url.endsWith('/card/recover-pin'));
    assert.deepEqual(JSON.parse(calls[0].options.body), { adminPuk: 'recovery-puk', newPin: '654321' });
    assert.ok(calls[1].url.endsWith('/card/reset'));
    assert.equal(JSON.parse(calls[1].options.body).newPuk, 'new-puk-2026-ok!');
    await agent.validateReset('old-puk', '123456', 'new-puk-2026-ok!');
    assert.ok(calls[2].url.endsWith('/card/reset-check'));
    assert.deepEqual(JSON.parse(calls[2].options.body), {
      adminPuk: 'old-puk',
      initialPin: '123456',
      newPuk: 'new-puk-2026-ok!',
    });
  } finally {
    globalThis.fetch = original;
  }
});
