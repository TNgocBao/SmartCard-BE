# Requirements and Analysis Checklist

## Coverage

- [x] Architecture overview
- [x] Component and deployment map
- [x] Data model summary
- [x] Account onboarding flow
- [x] Activation and password-first flow
- [x] Password login flow
- [x] Email OTP flow
- [x] Smart card flow
- [x] Existing WebAuthn backend flow
- [x] Session and refresh-token flow
- [x] RBAC and step-up authentication
- [x] Signing key lifecycle
- [x] Mail/outbox flow
- [x] FIDO2 USB/NFC analysis
- [x] Research references
- [x] Risks and acceptance criteria

## Clarified Existing Behavior

- [x] WebAuthn backend implementation exists.
- [x] Frontend WebAuthn registration and username-based login UI is implemented.
- [x] Smart card is a custom RSA challenge-response, not FIDO2.
- [x] Activation now requires password-first setup and TOTP.
- [x] Sensitive operations require recent AAL2.
- [x] External network/Nginx is separate from Docker app services.

## WebAuthn/FIDO2 Acceptance Items

- [ ] Browser registration with USB key
- [ ] Browser authentication with USB key
- [ ] Browser authentication with NFC key when supported
- [x] Explicit cross-platform authenticator selection for USB/NFC registration
- [x] Discoverable credential/passwordless login (click-based; virtual-authenticator integration covered)
- [x] Credential management UI
- [x] Credential revocation
- [x] Transport and AAGUID display
- [ ] Verified hardware-only admin policy (deferred; attestation `none` cannot prove hardware)
- [x] Role policy can reject backup-eligible assertions and require WebAuthn UV
- [x] Per-operation WebAuthn step-up policy
- [ ] Enterprise attestation policy
- [ ] End-to-end browser tests

The browser UI and backend integration are implemented, including discoverable login and virtual-authenticator coverage. Unchecked USB/NFC items require physical-device/browser validation; browser E2E and conditional mediation remain unimplemented.
