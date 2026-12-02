package vn.kma.idp.credential.dto;

import jakarta.validation.constraints.*;

public record EnrollmentChallengeRequest(
    @NotBlank @Pattern(regexp = "[0-9A-Fa-f]{32}") String cardIdentifier,
    @NotBlank @Size(max = 4096) String publicKeySpki,
    @NotBlank String transport) {
}
