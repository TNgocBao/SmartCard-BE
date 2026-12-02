package vn.kma.idp.credential.dto;

public record ReprovisionResponse(String credentialId, String cardIdentifier, String fingerprintSha256, String revokedOldCardIdentifier, String status) {
}
