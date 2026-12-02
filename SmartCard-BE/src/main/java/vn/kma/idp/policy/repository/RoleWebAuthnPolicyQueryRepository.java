package vn.kma.idp.policy.repository;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;
import vn.kma.idp.shared.Database;

@Repository
public class RoleWebAuthnPolicyQueryRepository {
    private final Database db;

    public RoleWebAuthnPolicyQueryRepository(Database db) {
        this.db = db;
    }

    public void requireRole(String roleId) {
        db.one("SELECT id FROM role WHERE id=?", roleId);
    }

    public void lockGovernance() {
        db.jdbc.queryForList("SELECT id FROM role WHERE role_code='SUPER_ADMIN' FOR UPDATE");
    }

    public void lockRole(String roleId) {
        db.one("SELECT id FROM role WHERE id=? FOR UPDATE", roleId);
    }

    public List<String> stepUpOperations(String roleId) {
        return db.jdbc.queryForList(
                "SELECT permission_code FROM role_webauthn_step_up WHERE role_id=? ORDER BY permission_code",
                String.class, roleId);
    }

    public List<Map<String, Object>> policiesForAccount(String accountId) {
        String now = Database.now();
        return db.jdbc.queryForList(
                "SELECT p.require_webauthn,p.allow_backup_eligible FROM role_webauthn_policy p " +
                "JOIN account_role_assignment ar ON ar.role_id=p.role_id " +
                "JOIN role r ON r.id=ar.role_id " +
                "WHERE ar.account_id=? AND ar.status='ACTIVE' AND r.is_active=true " +
                "AND (ar.valid_from IS NULL OR ar.valid_from<=?) " +
                "AND (ar.valid_until IS NULL OR ar.valid_until>?)",
                accountId, now, now);
    }

    public boolean requiresWebAuthnStepUp(String accountId, String permissionCode) {
        String now = Database.now();
        return db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM role_webauthn_step_up p " +
                "JOIN account_role_assignment ar ON ar.role_id=p.role_id " +
                "JOIN role r ON r.id=ar.role_id " +
                "WHERE ar.account_id=? AND p.permission_code=? AND ar.status='ACTIVE' AND r.is_active=true " +
                "AND (ar.valid_from IS NULL OR ar.valid_from<=?) " +
                "AND (ar.valid_until IS NULL OR ar.valid_until>?)",
                Integer.class, accountId, permissionCode, now, now) > 0;
    }

    public boolean hasStepUpOperations(String accountId) {
        String now = Database.now();
        return db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM role_webauthn_step_up p " +
                "JOIN account_role_assignment ar ON ar.role_id=p.role_id " +
                "JOIN role r ON r.id=ar.role_id " +
                "WHERE ar.account_id=? AND ar.status='ACTIVE' AND r.is_active=true " +
                "AND (ar.valid_from IS NULL OR ar.valid_from<=?) " +
                "AND (ar.valid_until IS NULL OR ar.valid_until>?)",
                Integer.class, accountId, now, now) > 0;
    }

    public void replaceStepUpOperations(String roleId, List<String> operations) {
        db.jdbc.update("DELETE FROM role_webauthn_step_up WHERE role_id=?", roleId);
        for (String operation : operations) {
            db.jdbc.update("INSERT INTO role_webauthn_step_up (role_id,permission_code) VALUES (?,?)",
                    roleId, operation);
        }
    }

    public List<String> accountsMissingCredential(String roleId, boolean allowBackupEligible) {
        String now = Database.now();
        return db.jdbc.queryForList(
                "SELECT DISTINCT a.id FROM account_role_assignment ar " +
                "JOIN account a ON a.id=ar.account_id JOIN role r ON r.id=ar.role_id " +
                "WHERE ar.role_id=? AND ar.status='ACTIVE' " +
                "AND (ar.valid_until IS NULL OR ar.valid_until>?) " +
                "AND NOT EXISTS (SELECT 1 FROM credential c JOIN webauthn_credential w ON w.credential_id=c.id " +
                "WHERE c.account_id=a.id AND c.credential_type='WEBAUTHN' AND c.status='ACTIVE' " +
                "AND (c.expires_at IS NULL OR c.expires_at>?) " +
                "AND (?=TRUE OR (w.backup_flags_verified_at IS NOT NULL AND w.backup_eligible=false)))",
                String.class, roleId, now, now, allowBackupEligible);
    }

    public boolean accountHasCredential(String accountId, boolean allowBackupEligible) {
        String now = Database.now();
        return db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM credential c JOIN webauthn_credential w ON w.credential_id=c.id " +
                "WHERE c.account_id=? AND c.credential_type='WEBAUTHN' AND c.status='ACTIVE' " +
                "AND (c.expires_at IS NULL OR c.expires_at>?) " +
                "AND (?=TRUE OR (w.backup_flags_verified_at IS NOT NULL AND w.backup_eligible=false))",
                Integer.class, accountId, now, allowBackupEligible) > 0;
    }

    public boolean hasOtherEligibleCredential(String accountId, String excludingId, boolean allowBackupEligible) {
        String now = Database.now();
        return db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM credential c JOIN webauthn_credential w ON w.credential_id=c.id " +
                "WHERE c.account_id=? AND c.id<>? AND c.credential_type='WEBAUTHN' AND c.status='ACTIVE' " +
                "AND (c.expires_at IS NULL OR c.expires_at>?) " +
                "AND (?=TRUE OR (w.backup_flags_verified_at IS NOT NULL AND w.backup_eligible=false))",
                Integer.class, accountId, excludingId, now, allowBackupEligible) > 0;
    }
}
