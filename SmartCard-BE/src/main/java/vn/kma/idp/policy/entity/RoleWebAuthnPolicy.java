package vn.kma.idp.policy.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "role_webauthn_policy")
public class RoleWebAuthnPolicy {
    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @Column(name = "role_id", length = 36, nullable = false, unique = true)
    private String roleId;

    @Column(name = "require_webauthn", nullable = false)
    private boolean requireWebAuthn;

    @Column(name = "allow_backup_eligible", nullable = false)
    private boolean allowBackupEligible;

    @Column(name = "updated_by", length = 36)
    private String updatedBy;

    @Column(name = "updated_at", length = 40)
    private String updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getRoleId() {
        return roleId;
    }

    public void setRoleId(String roleId) {
        this.roleId = roleId;
    }

    public boolean isRequireWebAuthn() {
        return requireWebAuthn;
    }

    public void setRequireWebAuthn(boolean requireWebAuthn) {
        this.requireWebAuthn = requireWebAuthn;
    }

    public boolean isAllowBackupEligible() {
        return allowBackupEligible;
    }

    public void setAllowBackupEligible(boolean allowBackupEligible) {
        this.allowBackupEligible = allowBackupEligible;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }

    public String getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(String updatedAt) {
        this.updatedAt = updatedAt;
    }
}
