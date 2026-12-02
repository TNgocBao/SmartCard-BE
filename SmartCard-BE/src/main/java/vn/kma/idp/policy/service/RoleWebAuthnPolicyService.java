package vn.kma.idp.policy.service;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.kma.idp.policy.dto.*;
import vn.kma.idp.policy.entity.RoleWebAuthnPolicy;
import vn.kma.idp.policy.repository.*;
import vn.kma.idp.rbac.domain.PermissionCatalog;
import vn.kma.idp.shared.*;

@Service
public class RoleWebAuthnPolicyService {
    private final RoleWebAuthnPolicyRepository policies;
    private final RoleWebAuthnPolicyQueryRepository queries;
    private final Database db;

    public RoleWebAuthnPolicyService(
            RoleWebAuthnPolicyRepository policies,
            RoleWebAuthnPolicyQueryRepository queries,
            Database db) {
        this.policies = policies;
        this.queries = queries;
        this.db = db;
    }

    public record EffectivePolicy(boolean requireWebAuthn, boolean allowBackupEligible) {
    }

    public EffectivePolicy forAccount(String accountId) {
        boolean requireWebAuthn = false;
        boolean allowBackupEligible = true;
        for (var policy : queries.policiesForAccount(accountId)) {
            requireWebAuthn |= Boolean.TRUE.equals(policy.get("require_webauthn"));
            allowBackupEligible &= Boolean.TRUE.equals(policy.get("allow_backup_eligible"));
        }
        return new EffectivePolicy(requireWebAuthn, allowBackupEligible);
    }

    public void requirePrimaryWebAuthn(String accountId, String method) {
        if (forAccount(accountId).requireWebAuthn() && !"WEBAUTHN_UV".equals(method)) {
            throw new ApiException(403, "WEBAUTHN_REQUIRED");
        }
    }

    public boolean allowsCredential(String accountId, boolean backupEligible) {
        return !backupEligible || forAccount(accountId).allowBackupEligible();
    }

    public boolean requiresStepUp(String accountId, String permissionCode) {
        return queries.requiresWebAuthnStepUp(accountId, permissionCode);
    }

    public boolean requiresWebAuthnCredential(String accountId) {
        var effective = forAccount(accountId);
        return effective.requireWebAuthn() || queries.hasStepUpOperations(accountId);
    }

    public void assertCredentialRemovalSafe(String accountId, String credentialId) {
        var effective = forAccount(accountId);
        if (requiresWebAuthnCredential(accountId) &&
                !queries.hasOtherEligibleCredential(accountId, credentialId, effective.allowBackupEligible())) {
            throw new ApiException(409, "LAST_POLICY_CREDENTIAL_PROTECTED");
        }
    }

    public RoleWebAuthnPolicyView get(String roleId) {
        queries.requireRole(roleId);
        var policy = policies.findByRoleId(roleId);
        return view(roleId, policy.map(RoleWebAuthnPolicy::isRequireWebAuthn).orElse(false),
                policy.map(RoleWebAuthnPolicy::isAllowBackupEligible).orElse(true),
                queries.stepUpOperations(roleId));
    }

    @Transactional
    public RoleWebAuthnPolicyView update(String actor, String roleId, RoleWebAuthnPolicyUpdate request) {
        queries.lockGovernance();
        queries.lockRole(roleId);
        List<String> operations = request.stepUpOperations().stream().distinct().sorted().toList();
        if (operations.size() != request.stepUpOperations().size()) {
            throw new ApiException(400, "DUPLICATE_STEP_UP_OPERATIONS");
        }
        if (!PermissionCatalog.CODES.containsAll(operations)) {
            throw new ApiException(400, "STEP_UP_OPERATION_NOT_ENFORCED");
        }

        boolean requiresCredential = Boolean.TRUE.equals(request.requireWebAuthn()) || !operations.isEmpty();
        if (requiresCredential &&
                !queries.accountsMissingCredential(roleId, Boolean.TRUE.equals(request.allowBackupEligible())).isEmpty()) {
            throw new ApiException(409, "ROLE_MEMBERS_NOT_ENROLLED");
        }

        var policy = policies.findByRoleId(roleId).orElseGet(() -> {
            var created = new RoleWebAuthnPolicy();
            created.setId(Database.id());
            created.setRoleId(roleId);
            return created;
        });
        policy.setRequireWebAuthn(Boolean.TRUE.equals(request.requireWebAuthn()));
        policy.setAllowBackupEligible(Boolean.TRUE.equals(request.allowBackupEligible()));
        policy.setUpdatedBy(actor);
        policy.setUpdatedAt(Database.now());
        policies.save(policy);
        queries.replaceStepUpOperations(roleId, operations);
        db.audit(actor, "role.webauthn_policy.updated", "role", roleId, "SUCCESS");
        return view(roleId, policy.isRequireWebAuthn(), policy.isAllowBackupEligible(), operations);
    }

    @Transactional
    public void assertRoleMembersEligible(String roleId) {
        queries.lockGovernance();
        queries.lockRole(roleId);
        var policy = policies.findByRoleId(roleId);
        if (policy.isEmpty()) {
            return;
        }
        boolean requiresCredential = policy.get().isRequireWebAuthn() || !queries.stepUpOperations(roleId).isEmpty();
        if (requiresCredential &&
                !queries.accountsMissingCredential(roleId, policy.get().isAllowBackupEligible()).isEmpty()) {
            throw new ApiException(409, "ROLE_MEMBERS_NOT_ENROLLED");
        }
    }

    @Transactional
    public void assertAssignmentEligible(String accountId, String roleId) {
        queries.lockGovernance();
        queries.lockRole(roleId);
        var policy = policies.findByRoleId(roleId);
        if (policy.isEmpty()) {
            return;
        }
        boolean requiresCredential = policy.get().isRequireWebAuthn() || !queries.stepUpOperations(roleId).isEmpty();
        if (requiresCredential &&
                !queries.accountHasCredential(accountId, policy.get().isAllowBackupEligible())) {
            throw new ApiException(409, "ROLE_POLICY_CREDENTIAL_REQUIRED");
        }
    }

    private RoleWebAuthnPolicyView view(
            String roleId, boolean requireWebAuthn, boolean allowBackupEligible, List<String> operations) {
        return new RoleWebAuthnPolicyView(roleId, requireWebAuthn, allowBackupEligible,
                operations, "NONE", false);
    }
}
