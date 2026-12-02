ALTER TABLE webauthn_credential ADD COLUMN backup_flags_verified_at VARCHAR(40) NULL;

CREATE TABLE role_webauthn_policy (
  id VARCHAR(36) PRIMARY KEY,
  role_id VARCHAR(36) NOT NULL,
  require_webauthn BOOLEAN NOT NULL DEFAULT FALSE,
  allow_backup_eligible BOOLEAN NOT NULL DEFAULT TRUE,
  updated_by VARCHAR(36),
  updated_at VARCHAR(40),
  UNIQUE (role_id),
  FOREIGN KEY (role_id) REFERENCES role(id),
  FOREIGN KEY (updated_by) REFERENCES account(id)
);

CREATE TABLE role_webauthn_step_up (
  role_id VARCHAR(36) NOT NULL,
  permission_code VARCHAR(255) NOT NULL,
  PRIMARY KEY (role_id, permission_code),
  FOREIGN KEY (role_id) REFERENCES role(id),
  FOREIGN KEY (permission_code) REFERENCES permission(permission_code)
);
