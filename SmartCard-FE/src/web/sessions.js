const methods = {
  PASSWORD: 'Mật khẩu',
  TOTP: 'Authenticator',
  SMART_CARD: 'Thẻ thông minh',
  WEBAUTHN: 'Passkey / Security Key',
  EMAIL_OTP: 'OTP email',
  RECOVERY_CODE: 'Mã khôi phục',
};

// Presentation only: session validity and authorization remain enforced by the BE.
export function sessionForDisplay(session, now = Date.now()) {
  const expiry = Date.parse(session.expires_at);
  const expired = session.status === 'ACTIVE' && Number.isFinite(expiry) && expiry <= now;
  const amr = session.amr;
  return {
    ...session,
    status: expired ? 'EXPIRED' : session.status,
    amr: amr
      ? (Array.isArray(amr) ? amr : String(amr).split('+'))
          .map((method) => methods[method] || method)
          .join(' + ')
      : amr,
  };
}
