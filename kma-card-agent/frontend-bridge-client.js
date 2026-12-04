/**
 * KMA Local Card Agent Client cho giao diện Web KMA Identity (SmartCard-FE).
 * Gọi trực tiếp Local Agent trên 127.0.0.1 — PIN và Admin PUK không bao giờ được gửi tới Backend IdP.
 */
export class KmaCardAgentClient {
  constructor({
    agentBaseUrl = 'http://127.0.0.1:18787',
    backendBaseUrl = '',
    clientHeaderName = 'X-KMA-Bridge-Client',
    clientHeaderValue = 'kma-idp-web-v1',
    authorizationProvider = null,
  } = {}) {
    this.agentBaseUrl = agentBaseUrl.replace(/\/$/, '');
    this.backendBaseUrl = backendBaseUrl.replace(/\/$/, '');
    this.clientHeaderName = clientHeaderName;
    this.clientHeaderValue = clientHeaderValue;
    this.authorizationProvider = authorizationProvider;
  }

  async _agentHeaders(extraHeaders = {}) {
    const headers = {
      [this.clientHeaderName]: this.clientHeaderValue,
      ...extraHeaders,
    };
    if (this.authorizationProvider) {
      const token = await this.authorizationProvider();
      if (typeof token === 'string' && token.trim()) {
        headers.Authorization = token.startsWith('Bearer ') ? token : `Bearer ${token}`;
      }
    }
    return headers;
  }

  async checkHealth() {
    const res = await fetch(`${this.agentBaseUrl}/health`, {
      method: 'GET',
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  async readCardIdentity() {
    const res = await fetch(`${this.agentBaseUrl}/card/identity`, {
      method: 'GET',
      headers: await this._agentHeaders(),
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  async readCardProfile() {
    const res = await fetch(`${this.agentBaseUrl}/card/profile`, {
      method: 'GET',
      headers: await this._agentHeaders(),
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  async signChallenge(payloadBase64, pin) {
    const res = await fetch(`${this.agentBaseUrl}/card/sign`, {
      method: 'POST',
      headers: await this._agentHeaders({
        'Content-Type': 'application/json',
      }),
      body: JSON.stringify({ payload: payloadBase64, pin }),
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  async changePin(currentPin, newPin) {
    const res = await fetch(`${this.agentBaseUrl}/card/change-pin`, {
      method: 'POST',
      headers: await this._agentHeaders({
        'Content-Type': 'application/json',
      }),
      body: JSON.stringify({ currentPin, newPin }),
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  /**
   * Reset thẻ (xóa profile cũ, sinh Card ID + khóa RSA-2048 mới, đặt PIN khởi tạo).
   */
  async resetCard({ adminPuk, initialPin }) {
    const res = await fetch(`${this.agentBaseUrl}/card/reset`, {
      method: 'POST',
      headers: await this._agentHeaders({
        'Content-Type': 'application/json',
      }),
      body: JSON.stringify({ adminPuk, initialPin }),
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  /**
   * Nạp thông tin cơ bản của user xuống thẻ và đọc ngược lại để xác nhận.
   */
  async provisionProfile({ adminPuk, userCode, fullName, orgUnit = '', issuedAt = new Date().toISOString() }) {
    const res = await fetch(`${this.agentBaseUrl}/card/provision`, {
      method: 'POST',
      headers: await this._agentHeaders({
        'Content-Type': 'application/json',
      }),
      body: JSON.stringify({ adminPuk, userCode, fullName, orgUnit, issuedAt }),
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  /**
   * Agent starts the backend challenge and signs it locally before backend verification.
   */
  async loginWithSmartCard({ username, pin }) {
    const signedRes = await fetch(`${this.agentBaseUrl}/card/login`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        [this.clientHeaderName]: this.clientHeaderValue,
      },
      body: JSON.stringify({ username, pin }),
      cache: 'no-store',
    });
    const signed = await this._parseJson(signedRes);

    const verifyRes = await fetch(`${this.backendBaseUrl}/api/v1/auth/smart-card/verify`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify({
        challengeId: signed.challengeId,
        signature: signed.signature,
      }),
    });
    return this._parseJson(verifyRes);
  }

  /**
   * Luồng quản trị Reset + Nạp lại thông tin user cho thẻ:
   * 1. Đọc oldCardIdentifier (để Backend thu hồi credential cũ nếu có)
   * 2. Reset & Re-key thẻ bằng Admin PUK + PIN khởi tạo
   * 3. Nạp profile cơ bản của user xuống thẻ
   * 4. Trả về bộ dữ liệu để Admin UI gửi lên Backend (gán thẻ mới + thu hồi thẻ cũ)
   */
  async resetAndProvisionCard({ adminPuk, initialPin, userCode, fullName, orgUnit }) {
    const previousIdentity = await this.readCardIdentity();
    const newIdentity = await this.resetCard({ adminPuk, initialPin });
    const provisionedProfile = await this.provisionProfile({
      adminPuk,
      userCode,
      fullName,
      orgUnit,
    });
    return {
      previousCardIdentifier: previousIdentity ? previousIdentity.cardIdentifier : null,
      newIdentity,
      profile: provisionedProfile,
    };
  }

  async _parseJson(res) {
    let data;
    try {
      data = await res.json();
    } catch {
      data = null;
    }

    const isObject = data !== null && typeof data === 'object' && !Array.isArray(data);
    if (!res.ok) {
      const err = new Error((isObject && data.message) || `HTTP ${res.status}`);
      err.status = res.status;
      err.errorCode = (isObject && data.errorCode) || 'REQUEST_FAILED';
      err.statusWord = (isObject && data.statusWord) || null;
      err.remainingTries = (isObject && data.remainingTries) ?? null;
      throw err;
    }

    if (!isObject || Object.keys(data).length === 0) {
      const err = new Error(`Invalid JSON response (HTTP ${res.status})`);
      err.status = res.status;
      err.errorCode = 'INVALID_AGENT_RESPONSE';
      throw err;
    }

    return data;
  }
}
