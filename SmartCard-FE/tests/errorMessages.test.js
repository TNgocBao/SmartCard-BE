import test from 'node:test';
import assert from 'node:assert/strict';
import { ApiClient } from '../src/web/api.js';
import { formatError } from '../src/web/errorMessages.js';

test('form errors use the field label and reason returned by the API', async () => {
  const api = new ApiClient(async () => Response.json({
    code: 'VALIDATION_ERROR', fields: ['email'], fieldReasons: { email: 'FORMAT' }, requestId: 'trace'
  }, { status: 400 }));
  await assert.rejects(api.send('POST', '/api/v1/accounts', {}), error => {
    assert.equal(formatError(error, [{ name: 'email', label: 'Email liên hệ' }]), 'Email liên hệ sai định dạng.');
    return true;
  });
});

test('password and PUK errors identify the precise failure', () => {
  assert.equal(formatError({ code: 'PASSWORD_TOO_SHORT' }), 'Mật khẩu mới cần ít nhất 6 ký tự.');
  assert.equal(formatError({ code: 'PUK_INVALID', remainingTries: 3 }), 'PUK không đúng. Còn 3 lần thử.');
  assert.equal(formatError({ code: 'PIN_INVALID' }), 'PIN không đúng.');
});

test('unexpected server errors keep the request ID', () => {
  assert.match(formatError({ code: 'INTERNAL_ERROR', status: 500, requestId: 'trace' }), /Mã tra cứu: trace$/);
});

test('Oracle applet installation failure is distinct from snapshot switching failure', () => {
  const message = formatError({ code: 'ORACLE_APPLET_INSTALL_FAILED', status: 503 });
  assert.match(message, /Không cài được applet/);
  assert.match(message, /file thẻ cũ được giữ nguyên/);
  assert.notEqual(message, formatError({ code: 'ORACLE_SWITCH_FAILED', status: 503 }));
});
