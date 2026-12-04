import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const source = await readFile(new URL('../../kma-card-agent/frontend-bridge-client.js', import.meta.url), 'utf8');
const { KmaCardAgentClient } = await import(`data:text/javascript;base64,${Buffer.from(source).toString('base64')}`);

test('reset does not proceed when the old card identity cannot be read', async () => {
  const originalFetch = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url) => {
    calls.push(url);
    return new Response(JSON.stringify({ errorCode: 'CARD_ACCESS_DENIED' }), { status: 403 });
  };
  try {
    const client = new KmaCardAgentClient({ authorizationProvider: () => 'test-token' });
    await assert.rejects(
      client.resetAndProvisionCard({ adminPuk: 'test-puk', initialPin: '123456', userCode: 'U1', fullName: 'User' }),
      error => error.status === 403 && error.errorCode === 'CARD_ACCESS_DENIED',
    );
    assert.deepEqual(calls.map(url => new URL(url).pathname), ['/card/identity']);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('successful responses with invalid or empty JSON are rejected', async () => {
  const originalFetch = globalThis.fetch;
  const client = new KmaCardAgentClient();
  try {
    for (const body of ['not-json', '{}']) {
      globalThis.fetch = async () => new Response(body, { status: 200 });
      await assert.rejects(client.readCardProfile(), error => error.errorCode === 'INVALID_AGENT_RESPONSE');
    }
  } finally {
    globalThis.fetch = originalFetch;
  }
});
