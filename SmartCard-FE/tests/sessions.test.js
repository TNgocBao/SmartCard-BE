import test from 'node:test';
import assert from 'node:assert/strict';
import { sessionForDisplay } from '../src/web/sessions.js';

const now = Date.parse('2026-12-26T11:30:00Z');

test('an expired ACTIVE database record is shown as expired without changing the record', () => {
  const raw = {
    id: 'old',
    status: 'ACTIVE',
    expires_at: '2026-12-05T08:36:30.455386703Z',
    amr: 'PASSWORD+TOTP',
  };
  const shown = sessionForDisplay(raw, now);
  assert.equal(shown.status, 'EXPIRED');
  assert.equal(shown.amr, 'Mật khẩu + Authenticator');
  assert.equal(raw.status, 'ACTIVE');
  assert.equal(raw.amr, 'PASSWORD+TOTP');
});

test('revocation takes precedence over expiry', () => {
  assert.equal(
    sessionForDisplay({ status: 'REVOKED', expires_at: '2026-01-01T00:00:00Z' }, now).status,
    'REVOKED',
  );
});

test('unexpired sessions stay active and the expiry boundary uses UTC offsets', () => {
  assert.equal(
    sessionForDisplay({ status: 'ACTIVE', expires_at: '2026-12-26T18:30:01+07:00' }, now).status,
    'ACTIVE',
  );
  assert.equal(
    sessionForDisplay({ status: 'ACTIVE', expires_at: '2026-12-26T18:30:00+07:00' }, now).status,
    'EXPIRED',
  );
});

test('missing or malformed expiry does not invent a server status', () => {
  for (const expires_at of [undefined, null, '', 'invalid'])
    assert.equal(sessionForDisplay({ status: 'ACTIVE', expires_at }, now).status, 'ACTIVE');
});

test('authentication method arrays and unknown values remain readable', () => {
  assert.equal(sessionForDisplay({ amr: ['SMART_CARD', 'CUSTOM'] }, now).amr, 'Thẻ thông minh + CUSTOM');
  assert.equal(sessionForDisplay({ amr: null }, now).amr, null);
});
