import test from 'node:test';
import assert from 'node:assert/strict';
import { AgentError, agent } from '../src/web/localCardAgent.js';
import { formatError } from '../src/web/errorMessages.js';
import { api } from '../src/web/api.js';

async function withFetch(fetch, action) {
  const original = globalThis.fetch;
  api.clear();
  globalThis.fetch = fetch;
  try {
    await action();
  } finally {
    globalThis.fetch = original;
    agent.select(null);
  }
}

async function rejects(action, code, verify = () => {}) {
  await assert.rejects(action, (error) => {
    assert.ok(error instanceof AgentError);
    assert.equal(error.code, code);
    const message = formatError(error);
    assert.ok(message && !message.includes(code));
    verify(error, message);
    return true;
  });
}

function stream(events) {
  return new Response(events.map((event) => JSON.stringify(event)).join('\n'), {
    headers: { 'Content-Type': 'application/x-ndjson' },
  });
}

const failureMessages = [
  ['N01', 'PIN_INVALID', 401, 4, 'PIN không đúng. Còn 4 lần thử.'],
  ['N02', 'PUK_INVALID', 401, 3, 'PUK không đúng. Còn 3 lần thử.'],
  ['N03', 'PIN_BLOCKED', 423, undefined, /PIN.*khóa/i],
  ['N04', 'PUK_BLOCKED', 423, undefined, /PUK.*khóa/i],
  ['N05', 'CARD_ACCESS_DENIED', 403, undefined, /quyền/i],
  ['N06', 'ORACLE_STATE_MISSING', 409, undefined, /file trạng thái/i],
  ['N07', 'CARD_MEMORY_INSUFFICIENT', 409, undefined, /bộ nhớ/i],
  ['N08', 'CARD_AUTHORIZATION_TIMEOUT', 503, undefined, /quá thời gian/i],
  ['N09', 'CARD_BACKEND_RESPONSE_INVALID', 502, undefined, /thông tin thẻ không hợp lệ/i],
  ['N10', 'CARD_DATA_INVALID', 409, undefined, /dữ liệu.*không hợp lệ/i],
];
for (const [id, code, status, tries, expected] of failureMessages) {
  test(`${id}: HTTP ${code} reaches the Vietnamese toast formatter`, async () => {
    await withFetch(
      async () => new Response(JSON.stringify({ errorCode: code, remainingTries: tries }), { status }),
      () =>
        rejects(
          () => agent.profile('123456'),
          code,
          (error, message) => {
            assert.equal(error.status, status);
            if (expected instanceof RegExp) assert.match(message, expected);
            else assert.equal(message, expected);
          },
        ),
    );
  });
}

test('N11: offline agent is reported as unavailable', async () => {
  await withFetch(
    async () => {
      throw new TypeError('fetch failed');
    },
    () => rejects(() => agent.profile('123456'), 'CARD_AGENT_UNAVAILABLE'),
  );
});
test('N12: read timeout is distinguishable from an offline agent', async () => {
  await withFetch(
    async () => {
      throw new DOMException('timeout', 'TimeoutError');
    },
    () => rejects(() => agent.profile('123456'), 'CARD_OPERATION_TIMEOUT'),
  );
});
test('N13: lost reset response requires checking the card before retry', async () => {
  await withFetch(
    async () => {
      throw new TypeError('lost response');
    },
    () =>
      rejects(
        () => agent.reset('99999999', '123456', '88888888'),
        'CARD_OPERATION_UNCERTAIN',
        (_, message) => assert.match(message, /kiểm tra PIN\/PUK/i),
      ),
  );
});
test('N14: lost PIN recovery response is uncertain', async () => {
  await withFetch(
    async () => {
      throw new TypeError('lost response');
    },
    () => rejects(() => agent.recoverPin('99999999', '654321'), 'CARD_OPERATION_UNCERTAIN'),
  );
});
test('N15: lost PUK change response is uncertain', async () => {
  await withFetch(
    async () => {
      throw new TypeError('lost response');
    },
    () => rejects(() => agent.changePuk('99999999', '88888888'), 'CARD_OPERATION_UNCERTAIN'),
  );
});
test('N16: lost PIN change response is uncertain', async () => {
  await withFetch(
    async () => {
      throw new TypeError('lost response');
    },
    () => rejects(() => agent.changePin('123456', '654321'), 'CARD_OPERATION_UNCERTAIN'),
  );
});
test('N17: response-body network failure preserves write uncertainty', async () => {
  await withFetch(
    async () => ({
      ok: true,
      headers: new Headers(),
      text: async () => {
        throw new TypeError('body disconnected');
      },
    }),
    () => rejects(() => agent.reset('99999999', '123456', '88888888'), 'CARD_OPERATION_UNCERTAIN'),
  );
});
test('N18: malformed successful JSON never becomes a success notification', async () => {
  await withFetch(
    async () => new Response('not json'),
    () => rejects(() => agent.profile('123456'), 'CARD_AGENT_ERROR'),
  );
});
test('N19: streamed PUK error retains its retry count and APDU status', async () => {
  await withFetch(
    async () =>
      stream([
        { type: 'error', errorCode: 'PUK_INVALID', status: 401, remainingTries: 2, statusWord: '63C2' },
      ]),
    () =>
      rejects(
        () => agent.provision('99999998', {}, () => {}),
        'PUK_INVALID',
        (error, message) => {
          assert.equal(error.status, 401);
          assert.equal(error.statusWord, '63C2');
          assert.equal(message, 'PUK không đúng. Còn 2 lần thử.');
        },
      ),
  );
});
test('N20: incomplete portrait transfer never reports success', async () => {
  await withFetch(
    async () => stream([{ type: 'progress', percent: 50 }]),
    () => rejects(() => agent.provision('99999999', {}, () => {}), 'PHOTO_TRANSFER_INTERRUPTED'),
  );
});

const invalidStreams = [
  ['N21', 'negative progress', [{ type: 'progress', percent: -1 }]],
  ['N22', 'progress above 100', [{ type: 'progress', percent: 101 }]],
  ['N23', 'non-integer progress', [{ type: 'progress', percent: 1.5 }]],
  [
    'N24',
    'regressing progress',
    [
      { type: 'progress', percent: 80 },
      { type: 'progress', percent: 20 },
    ],
  ],
  ['N25', 'unknown event type', [{ type: 'unexpected' }]],
  ['N26', 'missing committed result', [{ type: 'result' }]],
  ['N27', 'malformed committed result', [{ type: 'result', data: { photoBase64: 'AA==' } }]],
  ['N28', 'null event', [null]],
  [
    'N29',
    'events after commit',
    [
      { type: 'result', data: { provisioned: true } },
      { type: 'error', errorCode: 'CARD_MEMORY_INSUFFICIENT' },
    ],
  ],
];
for (const [id, description, events] of invalidStreams) {
  test(`${id}: reject ${description}`, async () => {
    await withFetch(
      async () => stream(events),
      () => rejects(() => agent.provision('99999999', {}, () => {}), 'PHOTO_TRANSFER_INTERRUPTED'),
    );
  });
}
test('N30: complete progress and committed result reach the caller once', async () => {
  await withFetch(
    async () =>
      stream([
        { type: 'progress', percent: 0 },
        { type: 'progress', percent: 100 },
        { type: 'result', data: { provisioned: true, photoBase64: 'JPEG' } },
      ]),
    async () => {
      const progress = [];
      const result = await agent.provision('99999999', {}, (percent) => progress.push(percent));
      assert.deepEqual(progress, [0, 100]);
      assert.deepEqual(result, { provisioned: true, photoBase64: 'JPEG' });
    },
  );
});
