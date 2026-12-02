CREATE TABLE webauthn_user_handle_lookup (
  id VARCHAR(36) PRIMARY KEY,
  account_id VARCHAR(36) NOT NULL UNIQUE,
  user_handle VARCHAR(128) NOT NULL UNIQUE
);

INSERT INTO webauthn_user_handle_lookup (id,account_id,user_handle)
SELECT id,id,webauthn_user_handle FROM account WHERE webauthn_user_handle IS NOT NULL;
