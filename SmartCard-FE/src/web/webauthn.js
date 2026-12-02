function invalidResponse() {
  return Object.assign(new Error('Invalid WebAuthn response'), { code: 'INVALID_SERVER_RESPONSE' });
}

export function decodeBase64Url(value) {
  if (typeof value !== 'string' || !value || !/^[A-Za-z0-9_-]+$/.test(value)) throw invalidResponse();
  const base64 = value.replaceAll('-', '+').replaceAll('_', '/').padEnd(Math.ceil(value.length / 4) * 4, '=');
  try {
    const binary = atob(base64);
    return Uint8Array.from(binary, character => character.charCodeAt(0));
  } catch {
    throw invalidResponse();
  }
}

export function encodeBase64Url(value) {
  const bytes = value instanceof ArrayBuffer
    ? new Uint8Array(value)
    : ArrayBuffer.isView(value)
      ? new Uint8Array(value.buffer, value.byteOffset, value.byteLength)
      : null;
  if (!bytes) throw invalidResponse();
  let binary = '';
  for (let offset = 0; offset < bytes.length; offset += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + 0x8000));
  }
  return btoa(binary).replaceAll('+', '-').replaceAll('/', '_').replace(/=+$/, '');
}

function decodeDescriptors(descriptors = []) {
  return descriptors.map(descriptor => ({ ...descriptor, id: decodeBase64Url(descriptor.id) }));
}

export function creationOptions(publicKey, authenticatorAttachment) {
  const authenticatorSelection = { ...publicKey.authenticatorSelection };
  if (authenticatorAttachment) authenticatorSelection.authenticatorAttachment = authenticatorAttachment;
  return {
    ...publicKey,
    challenge: decodeBase64Url(publicKey.challenge),
    user: { ...publicKey.user, id: decodeBase64Url(publicKey.user.id) },
    authenticatorSelection,
    excludeCredentials: decodeDescriptors(publicKey.excludeCredentials)
  };
}

export function assertionOptions(publicKey) {
  const options = {
    ...publicKey,
    challenge: decodeBase64Url(publicKey.challenge)
  };
  if (Array.isArray(publicKey.allowCredentials)) options.allowCredentials = decodeDescriptors(publicKey.allowCredentials);
  return options;
}

export function registrationPayload(credential, transactionToken) {
  const payload = {
    transactionToken,
    attestationObject: encodeBase64Url(credential.response.attestationObject),
    clientDataJSON: encodeBase64Url(credential.response.clientDataJSON)
  };
  const transports = credential.response.getTransports?.();
  if (Array.isArray(transports) && transports.length) payload.transports = transports;
  const residentKey = credential.getClientExtensionResults?.()?.credProps?.rk;
  if (typeof residentKey === 'boolean') payload.residentKey = residentKey;
  if (credential.authenticatorAttachment) payload.authenticatorAttachment = credential.authenticatorAttachment;
  return payload;
}

export function assertionPayload(credential, transactionToken) {
  return {
    transactionToken,
    credentialId: encodeBase64Url(credential.rawId),
    authenticatorData: encodeBase64Url(credential.response.authenticatorData),
    clientDataJSON: encodeBase64Url(credential.response.clientDataJSON),
    signature: encodeBase64Url(credential.response.signature),
    userHandle: credential.response.userHandle ? encodeBase64Url(credential.response.userHandle) : null
  };
}
