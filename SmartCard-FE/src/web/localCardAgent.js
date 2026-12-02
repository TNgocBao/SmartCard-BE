const BASE = 'http://127.0.0.1:18787';
const CLIENT_HEADER = 'kma-idp-web-v1';

export class AgentError extends Error {
  constructor(code, status = 0, detail = {}) { super(code); this.code = code; this.status = status; Object.assign(this, detail); }
}

async function request(method, path, body) {
  let response;
  try {
    response = await fetch(`${BASE}${path}`, {
      method,
      credentials: 'omit',
      cache: 'no-store',
      headers: { Accept: 'application/json', 'Content-Type': 'application/json', 'X-KMA-Bridge-Client': CLIENT_HEADER },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
    });
  } catch { throw new AgentError('CARD_AGENT_UNAVAILABLE'); }
  let data = {};
  try { const text = await response.text(); data = text ? JSON.parse(text) : {}; } catch { /* non-JSON response */ }
  if (!response.ok) throw new AgentError(data.errorCode || data.code || 'CARD_AGENT_ERROR', response.status, { remainingTries: data.remainingTries, statusWord: data.statusWord });
  return data;
}

// Transport (MOCK / SIMULATOR / PCSC) do chính Local Card Agent quyết định qua `agent.properties`
// (khóa `agent.transport`), KHÔNG do Web UI gửi kèm trong request.
export const agent = {
  health: () => request('GET', '/health'),
  identity: () => request('GET', '/card/identity'),
  sign: (payload, pin) => request('POST', '/card/sign', { payload, pin }),
  changePin: (currentPin, newPin) => request('POST', '/card/change-pin', { currentPin, newPin }),
  reset: (adminPuk, initialPin) => request('POST', '/card/reset', { adminPuk, initialPin }),
  provision: (adminPuk, profile) => request('POST', '/card/provision', { adminPuk, ...profile }),
  profile: () => request('GET', '/card/profile'),
};
