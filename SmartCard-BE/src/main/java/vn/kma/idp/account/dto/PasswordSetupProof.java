package vn.kma.idp.account.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PasswordSetupProof(
    @NotBlank @Size(min=14,max=72) String enrollmentToken,
    String password,
    String confirmPassword
) {}
