-- Keep revoked credentials as history. NULL entries do not occupy the unique slot.
-- Existing duplicate ACTIVE cards intentionally fail this migration rather than
-- silently choosing and revoking a user's card.
ALTER TABLE credential ADD COLUMN active_smart_card_account VARCHAR(36)
    GENERATED ALWAYS AS (CASE WHEN credential_type = 'SMART_CARD' AND status = 'ACTIVE' THEN account_id ELSE NULL END);
CREATE UNIQUE INDEX uq_credential_active_smart_card_account ON credential (active_smart_card_account);
