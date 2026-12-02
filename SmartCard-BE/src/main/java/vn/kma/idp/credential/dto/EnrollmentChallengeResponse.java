package vn.kma.idp.credential.dto;

public record EnrollmentChallengeResponse(String challengeId, String payload, String expiresAt, String algorithm) {
}
