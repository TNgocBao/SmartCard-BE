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
  } = {}) {
    this.agentBaseUrl = agentBaseUrl.replace(/\/$/, '');
    this.backendBaseUrl = backendBaseUrl.replace(/\/$/, '');
    this.clientHeaderName = clientHeaderName;
    this.clientHeaderValue = clientHeaderValue;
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
      headers: { [this.clientHeaderName]: this.clientHeaderValue },
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  async readCardProfile() {
    const res = await fetch(`${this.agentBaseUrl}/card/profile`, {
      method: 'GET',
      headers: { [this.clientHeaderName]: this.clientHeaderValue },
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  async signChallenge(payloadBase64, pin) {
    const res = await fetch(`${this.agentBaseUrl}/card/sign`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        [this.clientHeaderName]: this.clientHeaderValue,
      },
      body: JSON.stringify({ payload: payloadBase64, pin }),
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  async changePin(currentPin, newPin) {
    const res = await fetch(`${this.agentBaseUrl}/card/change-pin`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        [this.clientHeaderName]: this.clientHeaderValue,
      },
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
      headers: {
        'Content-Type': 'application/json',
        [this.clientHeaderName]: this.clientHeaderValue,
      },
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
      headers: {
        'Content-Type': 'application/json',
        [this.clientHeaderName]: this.clientHeaderValue,
      },
      body: JSON.stringify({ adminPuk, userCode, fullName, orgUnit, issuedAt }),
      cache: 'no-store',
    });
    return this._parseJson(res);
  }

  /**
   * Luồng đăng nhập tập trung: đọc Card ID -> xin challenge Backend -> ký tại Agent -> verify tại Backend.
   */
  async loginWithSmartCard({ username, pin }) {
    const identity = await this.readCardIdentity();

    const challengeRes = await fetch(`${this.backendBaseUrl}/api/v1/auth/smart-card/challenge`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify({
        username,
        cardIdentifier: identity.cardIdentifier,
      }),
    });
    const challenge = await this._parseJson(challengeRes);

    const signed = await this.signChallenge(challenge.payload, pin);

    const verifyRes = await fetch(`${this.backendBaseUrl}/api/v1/auth/smart-card/verify`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify({
        challengeId: challenge.challengeId,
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
    const previousIdentity = await this.readCardIdentity().catch(() => null);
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
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      const err = new Error(data.message || `HTTP ${res.status}`);
      err.status = res.status;
      err.errorCode = data.errorCode || 'REQUEST_FAILED';
      err.statusWord = data.statusWord || null;
      err.remainingTries = data.remainingTries ?? null;
      throw err;
    }
    return data;
  }
}
