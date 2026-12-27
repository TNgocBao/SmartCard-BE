import { createHash, createPublicKey, randomBytes, verify } from 'node:crypto';

export const random = () => randomBytes(32).toString('base64url');
export const challenge = (value) => createHash('sha256').update(value).digest('base64url');

export function verifyIdToken(raw, { issuer, clientId, nonce, accessToken, keys, now = Date.now() / 1000 }) {
  if (typeof raw !== 'string' || raw.length > 16384) throw new Error('INVALID_ID_TOKEN');
  const parts = raw.split('.');
  if (parts.length !== 3 || parts.some((part) => !/^[A-Za-z0-9_-]+$/.test(part)))
    throw new Error('INVALID_ID_TOKEN');
  const header = JSON.parse(Buffer.from(parts[0], 'base64url'));
  const claims = JSON.parse(Buffer.from(parts[1], 'base64url'));
  if (header.alg !== 'RS256' || typeof header.kid !== 'string') throw new Error('INVALID_ID_TOKEN');
  const matching = keys.filter(
    (key) =>
      key.kid === header.kid &&
      key.kty === 'RSA' &&
      (!key.use || key.use === 'sig') &&
      (!key.alg || key.alg === 'RS256'),
  );
  if (matching.length !== 1) throw new Error('INVALID_ID_TOKEN');
  const key = createPublicKey({ key: matching[0], format: 'jwk' });
  if (
    key.asymmetricKeyDetails.modulusLength < 2048 ||
    !verify('RSA-SHA256', Buffer.from(`${parts[0]}.${parts[1]}`), key, Buffer.from(parts[2], 'base64url'))
  )
    throw new Error('INVALID_ID_TOKEN');
  const audiences = typeof claims.aud === 'string' ? [claims.aud] : claims.aud;
  if (
    claims.iss !== issuer ||
    !Array.isArray(audiences) ||
    !audiences.includes(clientId) ||
    (audiences.length > 1 && claims.azp !== clientId) ||
    claims.token_use !== 'id' ||
    typeof claims.sub !== 'string' ||
    !claims.sub ||
    !Number.isInteger(claims.exp) ||
    claims.exp <= now - 30 ||
    !Number.isInteger(claims.iat) ||
    claims.iat > now + 30 ||
    (claims.nbf !== undefined && (!Number.isInteger(claims.nbf) || claims.nbf > now + 30)) ||
    (nonce !== undefined && claims.nonce !== nonce)
  )
    throw new Error('INVALID_ID_TOKEN');
  const expectedHash = createHash('sha256')
    .update(accessToken)
    .digest()
    .subarray(0, 16)
    .toString('base64url');
  if (claims.at_hash !== expectedHash) throw new Error('INVALID_ID_TOKEN');
  return claims;
}

export function baseUrl(value, internal = false) {
  const url = new URL(value);
  if (
    url.username ||
    url.password ||
    url.search ||
    url.hash ||
    !['', '/'].includes(url.pathname) ||
    !(
      url.protocol === 'https:' ||
      (url.protocol === 'http:' &&
        (['localhost', '127.0.0.1', '[::1]'].includes(url.hostname) ||
          (internal && url.hostname === 'backend')))
    )
  )
    throw new Error('INVALID_SSO_CONFIG');
  return url.origin;
}

export async function jsonResponse(response) {
  const reader = response.body?.getReader();
  if (!reader) throw new Error('IDP_UNAVAILABLE');
  const chunks = [];
  let size = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      if (size > 65536) throw new Error('IDP_UNAVAILABLE');
      chunks.push(value);
    }
  } finally {
    await reader.cancel().catch(() => {});
  }
  const data = JSON.parse(Buffer.concat(chunks).toString('utf8'));
  if (!response.ok)
    throw new Error(response.status === 400 || response.status === 401 ? 'SESSION_ENDED' : 'IDP_UNAVAILABLE');
  return data;
}

/** Coalesce refreshes so simultaneous profile requests never reuse the same token. */
export async function renewSession(session, exchange, validate) {
  if (session.refreshUncertain) throw new Error('SESSION_UNCERTAIN');
  if (session.expires >= Date.now() + 15000) return;
  if (!session.refresh_token) throw new Error('SESSION_ENDED');
  if (!session.refreshing)
    session.refreshing = (async () => {
      try {
        const next = await exchange({ grant_type: 'refresh_token', refresh_token: session.refresh_token });
        const claims = await validate(next);
        if (claims.sub !== session.subject) throw new Error('INVALID_ID_TOKEN');
        Object.assign(session, next, { refresh_token: next.refresh_token, expires: Date.now() + next.expires_in * 1000 });
      } catch (error) {
        session.refreshUncertain = true;
        session.refresh_token = undefined;
        if (['SESSION_ENDED', 'INVALID_ID_TOKEN'].includes(error.message)) throw error;
        throw new Error('SESSION_UNCERTAIN');
      }
    })();
  try {
    await session.refreshing;
  } finally {
    delete session.refreshing;
  }
}
