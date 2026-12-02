package vn.kma.idp.account.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PasswordSetupProof(
    @NotBlank @Size(min=14,max=72) String enrollmentToken,
    @NotBlank @Size(min=14,max=72) @Pattern(regexp="(?=.*[A-Z])(?=.*[a-z])(?=.*[0-9])(?=.*[^A-Za-z0-9]).*",message="PASSWORD_COMPLEXITY_REQUIRED") String password,
    @NotBlank @Size(min=14,max=72) String confirmPassword
) {}
