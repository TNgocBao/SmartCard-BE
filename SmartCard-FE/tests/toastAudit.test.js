import test from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import messages from '../src/web/errors.json' with { type: 'json' };
import { formatError } from '../src/web/errorMessages.js';

const root = fileURLToPath(new URL('../../', import.meta.url));
function sourceFiles(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
    const name = path.join(directory, entry.name);
    return entry.isDirectory() ? sourceFiles(name) : /\.(java|jsx?)$/.test(name) ? [name] : [];
  });
}

test('all literal error codes emitted by production FE, BE and Agent have a translation', () => {
  const codes = new Set();
  for (const directory of [
    'SmartCard-FE/src/web',
    'SmartCard-BE/src/main/java',
    'kma-card-agent/src/main/java',
  ]) {
    for (const filename of sourceFiles(path.join(root, directory))) {
      const source = readFileSync(filename, 'utf8');
      for (const pattern of [
        /new\s+(?:ApiException|CardOperationException)\s*\([^;\n]*?"([A-Z][A-Z0-9_]+)"/g,
        /(?:new\s+(?:ApiError|AgentError)\s*\(|code\s*:)\s*['"]([A-Z][A-Z0-9_]+)['"]/g,
        /ErrorResponses\.(?:response|problem)\s*\([^;\n]*?"([A-Z][A-Z0-9_]+)"/g,
      ])
        for (const match of source.matchAll(pattern)) codes.add(match[1]);
    }
  }
  assert.ok(codes.size > 100, 'Production coverage unexpectedly shrank');
  const special = new Set(['PIN_INVALID', 'PUK_INVALID']);
  assert.deepEqual(
    [...codes].filter((code) => !special.has(code) && !Object.hasOwn(messages, code)),
    [],
  );
});

for (const [code, text] of Object.entries(messages)) {
  test(`toast ${code} uses readable text and never exposes raw backend details`, () => {
    assert.ok(text.trim().length >= 12);
    assert.ok(!text.includes(code));
    assert.doesNotMatch(text, /v1\.1|stacktrace|java\.lang\.|jdbc:mysql|private-test-secret/i);
    assert.equal(
      formatError({ code, message: 'private-test-secret', detail: 'jdbc:mysql://private/db' }),
      text,
    );
  });
}

test('blocked PIN guides non-destructive recovery; blocked PUK does not promise recovery', () => {
  assert.match(formatError({ code: 'PIN_BLOCKED' }), /PUK.*giữ dữ liệu/);
  assert.doesNotMatch(formatError({ code: 'PIN_BLOCKED' }), /xóa|cấp lại/);
  assert.match(formatError({ code: 'PUK_BLOCKED' }), /Ngừng thử/);
});
test('known service error takes priority over an unrelated DOM exception name', () => {
  assert.equal(
    formatError({ code: 'CARD_OPERATION_TIMEOUT', name: 'TimeoutError' }),
    messages.CARD_OPERATION_TIMEOUT,
  );
  assert.match(formatError({ name: 'NotAllowedError' }), /Passkey/);
});
test('invalid retry counters are hidden', () => {
  for (const remainingTries of [-1, 16, 1.5, '3', null])
    assert.equal(formatError({ code: 'PIN_INVALID', remainingTries }), 'PIN không đúng.');
});
test('validation uses a human label without leaking unknown technical field names', () => {
  assert.equal(
    formatError(
      { code: 'VALIDATION_ERROR', fields: ['internalSecret'], fieldReasons: { internalSecret: 'REQUIRED' } },
      null,
    ),
    'Trường dữ liệu cần nhập.',
  );
});
test('unknown errors use useful HTTP fallbacks without showing server exception text', () => {
  for (const status of [400, 401, 403, 404, 405, 406, 409, 410, 413, 415, 423, 429, 500, 502, 503]) {
    const text = formatError({ code: 'UNRECOGNIZED', status, message: 'private-test-secret' });
    assert.ok(text.length > 12);
    assert.doesNotMatch(text, /UNRECOGNIZED|private-test-secret/);
    assert.notEqual(text, 'Không hoàn tất được thao tác. Hãy thử lại.');
  }
});
