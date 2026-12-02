ALTER TABLE smart_card_credential ADD COLUMN revoked_at VARCHAR(40) NULL;
ALTER TABLE smart_card_credential ADD COLUMN revoked_by VARCHAR(36) NULL;
ALTER TABLE smart_card_credential ADD COLUMN revoke_reason VARCHAR(255) NULL;

CREATE TABLE smart_card_enrollment_challenge (
  id VARCHAR(36) PRIMARY KEY,
  admin_account_id VARCHAR(36) NOT NULL,
  target_account_id VARCHAR(36) NOT NULL,
  card_identifier VARCHAR(255) NOT NULL,
  public_key_fingerprint VARCHAR(64) NOT NULL,
  transport VARCHAR(255) NOT NULL,
  payload_bytes BLOB NOT NULL,
  created_at VARCHAR(40),
  expires_at VARCHAR(40) NOT NULL,
  consumed_at VARCHAR(40)
);

CREATE INDEX ix_smart_card_enrollment_challenge_expires ON smart_card_enrollment_challenge (expires_at);
