package vn.kma.idp.credential.repository;

import java.util.*;
import org.springframework.stereotype.Repository;
import vn.kma.idp.shared.Database;

/**
 * Enrollment challenge storage uses a pessimistic `SELECT ... FOR UPDATE` row lock so concurrent
 * re-provision requests cannot consume the same challenge. Kept as a JdbcTemplate repository (no
 * JPA entity) because `payload_bytes` is a BLOB and this mirrors the existing smart-card challenge flow.
 */
@Repository
public class SmartCardEnrollmentChallengeRepository {
    private final Database db;

    public SmartCardEnrollmentChallengeRepository(Database db) {
        this.db = db;
    }

    public Map<String, Object> findByIdForUpdate(String id) {
        var rows = db.jdbc.queryForList(
            "SELECT id, admin_account_id, target_account_id, card_identifier, public_key_fingerprint, transport, payload_bytes, created_at, expires_at, consumed_at " +
            "FROM smart_card_enrollment_challenge WHERE id = ? FOR UPDATE", id);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public int markConsumed(String id, String now) {
        return db.jdbc.update("UPDATE smart_card_enrollment_challenge SET consumed_at = ? WHERE id = ? AND consumed_at IS NULL", now, id);
    }
}
