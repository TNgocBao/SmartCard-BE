package vn.kma.idp.policy.dto;

import java.util.List;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RoleWebAuthnPolicyUpdate(
        @NotNull Boolean requireWebAuthn,
        @NotNull Boolean allowBackupEligible,
        @NotNull @Size(max = 15) List<@NotNull @Size(max = 255) String> stepUpOperations) {
}
