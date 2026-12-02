package vn.kma.idp.credential.dto;

import jakarta.validation.constraints.*;

public record ReprovisionRequest(
    @Pattern(regexp = "[0-9A-Fa-f]{32}") String oldCardIdentifier,
    @NotBlank @Pattern(regexp = "[0-9a-fA-F-]{36}") String challengeId,
    @NotBlank @Pattern(regexp = "[0-9A-Fa-f]{32}") String cardIdentifier,
    @NotBlank @Size(max = 4096) String publicKeySpki,
    @NotBlank String transport,
    @NotBlank @Size(max = 1024) String popSignature,
    @Size(max = 255) String reason) {
}
