import test from 'node:test';
import assert from 'node:assert/strict';
import {
  assertionOptions,
  assertionPayload,
  creationOptions,
  decodeBase64Url,
  encodeBase64Url,
  registrationPayload
} from '../src/web/webauthn.js';

const bytes = (...values) => Uint8Array.from(values).buffer;

test('base64url binary conversion round-trips without padding', () => {
  const source = bytes(0, 1, 2, 250, 251, 252);
  const encoded = encodeBase64Url(source);
  assert.equal(encoded.includes('='), false);
  assert.deepEqual([...decodeBase64Url(encoded)], [0, 1, 2, 250, 251, 252]);
});

test('registration options decode challenge, user handle, and excluded credential IDs', () => {
  const result = creationOptions({
    challenge: 'AQID',
    user: { id: 'BAUG', name: 'member' },
    excludeCredentials: [{ type: 'public-key', id: 'BwgJ', transports: ['usb'] }]
  });
  assert.deepEqual([...new Uint8Array(result.challenge)], [1, 2, 3]);
  assert.deepEqual([...new Uint8Array(result.user.id)], [4, 5, 6]);
  assert.deepEqual([...new Uint8Array(result.excludeCredentials[0].id)], [7, 8, 9]);
  assert.deepEqual(result.excludeCredentials[0].transports, ['usb']);
});

test('external security-key registration requests a cross-platform authenticator', () => {
  const publicKey = {
    challenge: 'AQID',
    user: { id: 'BAUG', name: 'member' },
    authenticatorSelection: { residentKey: 'preferred', userVerification: 'required' }
  };
  const result = creationOptions(publicKey, 'cross-platform');
  assert.equal(result.authenticatorSelection.authenticatorAttachment, 'cross-platform');
  assert.equal(result.authenticatorSelection.userVerification, 'required');
  assert.equal(publicKey.authenticatorSelection.authenticatorAttachment, undefined);
});

test('authentication options decode challenge and allowed credential IDs', () => {
  const result = assertionOptions({
    challenge: 'AQID',
    allowCredentials: [{ type: 'public-key', id: 'BAUG' }]
  });
  assert.deepEqual([...new Uint8Array(result.challenge)], [1, 2, 3]);
  assert.deepEqual([...new Uint8Array(result.allowCredentials[0].id)], [4, 5, 6]);
});

test('discoverable authentication preserves an omitted allow-credentials list', () => {
  const result = assertionOptions({ challenge: 'AQID', userVerification: 'required' });
  assert.equal(Object.hasOwn(result, 'allowCredentials'), false);
});

test('registration response serializes attestation and safe authenticator metadata', () => {
  const result = registrationPayload({
    response: {
      attestationObject: bytes(1, 2),
      clientDataJSON: bytes(3, 4),
      getTransports: () => ['usb', 'nfc']
    },
    getClientExtensionResults: () => ({ credProps: { rk: true } }),
    authenticatorAttachment: 'cross-platform'
  }, 'transaction');
  assert.deepEqual(result, {
    transactionToken: 'transaction',
    attestationObject: 'AQI',
    clientDataJSON: 'AwQ',
    transports: ['usb', 'nfc'],
    residentKey: true,
    authenticatorAttachment: 'cross-platform'
  });
});

test('assertion response serializes credential, signature, and optional user handle', () => {
  const result = assertionPayload({
    rawId: bytes(1, 2),
    response: {
      authenticatorData: bytes(3, 4),
      clientDataJSON: bytes(5, 6),
      signature: bytes(7, 8),
      userHandle: null
    }
  }, 'transaction');
  assert.deepEqual(result, {
    transactionToken: 'transaction',
    credentialId: 'AQI',
    authenticatorData: 'AwQ',
    clientDataJSON: 'BQY',
    signature: 'Bwg',
    userHandle: null
  });
});

test('invalid server-encoded WebAuthn data is rejected', () => {
  assert.throws(() => decodeBase64Url('not base64url!'), { code: 'INVALID_SERVER_RESPONSE' });
});
