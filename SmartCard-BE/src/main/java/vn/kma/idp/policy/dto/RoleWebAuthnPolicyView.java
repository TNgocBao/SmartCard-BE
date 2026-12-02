package vn.kma.idp.policy.dto;

import java.util.List;

public record RoleWebAuthnPolicyView(
        String roleId,
        boolean requireWebAuthn,
        boolean allowBackupEligible,
        List<String> stepUpOperations,
        String attestationPolicy,
        boolean hardwareVerified) {
}
