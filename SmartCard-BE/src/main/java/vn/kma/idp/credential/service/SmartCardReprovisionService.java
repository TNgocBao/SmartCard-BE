package vn.kma.idp.credential.service;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.kma.idp.credential.dto.EnrollmentChallengeRequest;
import vn.kma.idp.credential.dto.ReprovisionRequest;
import vn.kma.idp.credential.repository.SmartCardEnrollmentChallengeRepository;
import vn.kma.idp.security.UserPrincipal;
import vn.kma.idp.shared.ApiException;
import vn.kma.idp.shared.Database;
import vn.kma.idp.shared.Time;

/** Admin-only smart card reset/re-provision with enrollment proof-of-possession. */
@Service
public class SmartCardReprovisionService {
    private static final byte[] ENROLL_PREFIX = "KMA-IDP-SMARTCARD-ENROLL-V1:".getBytes(StandardCharsets.US_ASCII);
    private static final int CHALLENGE_TTL_SECONDS = 60;

    private final Database db;
    private final SmartCardEnrollmentChallengeRepository challenges;
    private final boolean allowSimulator;
    private final SecureRandom random = new SecureRandom();

    public SmartCardReprovisionService(Database db, SmartCardEnrollmentChallengeRepository challenges, Environment env) {
        this.db = db;
        this.challenges = challenges;
        this.allowSimulator = env.getProperty("app.allow-simulator", Boolean.class, false);
    }

    private static String normalizeCardIdentifier(String value) {
        if (value == null) throw new ApiException(400, "VALIDATION_ERROR");
        String upper = value.trim().toUpperCase(Locale.ROOT);
        if (!upper.matches("[0-9A-F]{32}")) throw new ApiException(400, "VALIDATION_ERROR");
        return upper;
    }

    private static String fingerprintOf(String publicKeySpki) {
        try {
            byte[] der = Base64.getDecoder().decode(publicKeySpki);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(der)).toUpperCase(Locale.ROOT);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ApiException(400, "INVALID_RSA_PUBLIC_KEY");
        }
    }

    private static RSAPublicKey parseRsaKey(String publicKeySpki) {
        try {
            var key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeySpki)));
            if (key.getModulus().bitLength() < 2048 || !key.getPublicExponent().equals(java.math.BigInteger.valueOf(65537))) throw new IllegalArgumentException();
            return key;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ApiException(400, "INVALID_RSA_PUBLIC_KEY");
        }
    }

    private void validateTransport(String transport) {
        if (transport == null || !Set.of("SIMULATOR", "PCSC").contains(transport)) throw new ApiException(400, "INVALID_TRANSPORT");
        if ("SIMULATOR".equals(transport) && !allowSimulator) throw new ApiException(403, "SIMULATOR_DISABLED");
    }

    public Map<String, Object> lookup(String cardIdentifier) {
        String id = normalizeCardIdentifier(cardIdentifier);
        var rows = db.jdbc.queryForList(
            "SELECT c.account_id AS account_id, a.username AS username, p.display_name AS full_name, s.status AS status, s.public_key_spki AS public_key_spki " +
            "FROM smart_card_credential s JOIN credential c ON c.id = s.credential_id " +
            "JOIN account a ON a.id = c.account_id " +
            "JOIN identity i ON i.id = a.identity_id " +
            "JOIN person p ON p.id = i.person_id " +
            "WHERE s.card_identifier = ? AND s.status = 'ACTIVE' AND c.status = 'ACTIVE'", id);
        if (rows.isEmpty()) return Map.of("assigned", false);
        var row = rows.getFirst();
        var result = new LinkedHashMap<String, Object>();
        result.put("assigned", true);
        result.put("accountId", row.get("account_id"));
        result.put("username", row.get("username"));
        result.put("fullName", row.get("full_name"));
        result.put("status", row.get("status"));
        result.put("fingerprintSha256", fingerprintOf(row.get("public_key_spki").toString()));
        return result;
    }

    @Transactional
    public Map<String, Object> enrollmentChallenge(UserPrincipal admin, String targetAccountId, EnrollmentChallengeRequest request) {
        validateTransport(request.transport());
        String cardId = normalizeCardIdentifier(request.cardIdentifier());
        parseRsaKey(request.publicKeySpki());
        requireEnrollableAccount(targetAccountId);

        var conflicts = db.jdbc.queryForList(
            "SELECT s.credential_id FROM smart_card_credential s JOIN credential c ON c.id = s.credential_id " +
            "WHERE s.card_identifier = ? AND s.status = 'ACTIVE' AND c.status = 'ACTIVE' AND c.account_id <> ?", cardId, targetAccountId);
        if (!conflicts.isEmpty()) throw new ApiException(409, "CARD_ALREADY_ASSIGNED");

        byte[] nonce = new byte[32];
        random.nextBytes(nonce);
        byte[] payload = new byte[ENROLL_PREFIX.length + nonce.length];
        System.arraycopy(ENROLL_PREFIX, 0, payload, 0, ENROLL_PREFIX.length);
        System.arraycopy(nonce, 0, payload, ENROLL_PREFIX.length, nonce.length);
        String expiresAt = Time.format(Instant.now().plusSeconds(CHALLENGE_TTL_SECONDS));
        String challengeId = db.insert("smart_card_enrollment_challenge", Map.of(
            "admin_account_id", admin.accountId(),
            "target_account_id", targetAccountId,
            "card_identifier", cardId,
            "public_key_fingerprint", fingerprintOf(request.publicKeySpki()),
            "transport", request.transport(),
            "payload_bytes", payload,
            "created_at", Database.now(),
            "expires_at", expiresAt));
        db.audit(admin.accountId(), "credential.smartcard.enrollment-challenge", "smart_card_enrollment_challenge", challengeId, "SUCCESS");
        return Map.of("challengeId", challengeId, "payload", Base64.getEncoder().encodeToString(payload), "expiresAt", expiresAt, "algorithm", "SHA256withRSA");
    }

    private void requireEnrollableAccount(String accountId) {
        var rows = db.jdbc.queryForList("SELECT status, is_locked FROM account WHERE id = ?", accountId);
        if (rows.isEmpty()) throw new ApiException(409, "ACCOUNT_NOT_ENROLLABLE");
        var account = rows.getFirst();
        if (!Set.of("ACTIVE", "PENDING_ACTIVATION").contains(account.get("status")) || Boolean.TRUE.equals(account.get("is_locked"))) {
            throw new ApiException(409, "ACCOUNT_NOT_ENROLLABLE");
        }
    }

    @Transactional
    public Map<String, Object> reprovision(UserPrincipal admin, String targetAccountId, ReprovisionRequest request) {
        validateTransport(request.transport());
        String newCardId = normalizeCardIdentifier(request.cardIdentifier());
        RSAPublicKey key = parseRsaKey(request.publicKeySpki());
        String fingerprint = fingerprintOf(request.publicKeySpki());

        var challenge = challenges.findByIdForUpdate(request.challengeId());
        if (challenge == null) throw new ApiException(401, "AUTHENTICATION_FAILED");
        if (challenge.get("consumed_at") != null) throw new ApiException(410, "CHALLENGE_EXPIRED");
        if (Instant.parse(challenge.get("expires_at").toString()).isBefore(Instant.now())) throw new ApiException(410, "CHALLENGE_EXPIRED");
        if (!admin.accountId().equals(challenge.get("admin_account_id")) || !targetAccountId.equals(challenge.get("target_account_id"))) throw new ApiException(403, "ACCESS_DENIED");
        if (!newCardId.equals(challenge.get("card_identifier"))) throw new ApiException(400, "VALIDATION_ERROR");
        if (!fingerprint.equals(challenge.get("public_key_fingerprint"))) throw new ApiException(400, "INVALID_RSA_PUBLIC_KEY");
        if (!request.transport().equals(challenge.get("transport"))) throw new ApiException(400, "INVALID_TRANSPORT");

        byte[] payload = (byte[]) challenge.get("payload_bytes");
        try {
            var verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(key);
            verifier.update(payload);
            if (!verifier.verify(Base64.getDecoder().decode(request.popSignature()))) throw new ApiException(401, "AUTHENTICATION_FAILED");
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ApiException(401, "AUTHENTICATION_FAILED");
        }

        // Serialize enrollment and replacement for the same account. Never rely
        // on the caller to enumerate its old cards (a lost card may be absent).
        db.one("SELECT id FROM account WHERE id = ? FOR UPDATE", targetAccountId);
        requireEnrollableAccount(targetAccountId);
        var existingCard = db.jdbc.queryForList("SELECT status FROM smart_card_credential WHERE card_identifier = ?", newCardId);
        if (!existingCard.isEmpty()) throw new ApiException(409,
            "ACTIVE".equals(existingCard.getFirst().get("status")) ? "CARD_ALREADY_ASSIGNED" : "CARD_IDENTIFIER_RETIRED");
        challenges.markConsumed(request.challengeId(), Database.now());

        var oldCards = db.jdbc.queryForList(
            "SELECT credential_identifier FROM credential WHERE account_id = ? AND credential_type = 'SMART_CARD' AND status = 'ACTIVE'", targetAccountId);
        String revokedOld = null;
        for (var oldCard : oldCards) {
            revokedOld = revokeActiveCard(targetAccountId, oldCard.get("credential_identifier").toString(), admin.accountId(), request.reason());
        }
        if (!oldCards.isEmpty()) {
            db.jdbc.update("UPDATE idp_session SET status = 'REVOKED', revoked_at = ? WHERE account_id = ? AND status = 'ACTIVE'", Database.now(), targetAccountId);
            db.jdbc.update("UPDATE refresh_token SET status = 'REVOKED', revoked_at = ? WHERE account_id = ? AND status = 'ACTIVE'", Database.now(), targetAccountId);
        }

        String credentialId = db.insert("credential", Map.of(
            "account_id", targetAccountId,
            "credential_type", "SMART_CARD",
            "credential_name", "Java Card " + newCardId.substring(0, 8),
            "credential_identifier", newCardId,
            "status", "ACTIVE",
            "registered_at", Database.now()));
        db.insert("smart_card_credential", Map.of(
            "credential_id", credentialId,
            "card_identifier", newCardId,
            "public_key_spki", request.publicKeySpki(),
            "algorithm", "SHA256withRSA",
            "transport", request.transport(),
            "status", "ACTIVE",
            "created_at", Database.now()));
        db.audit(admin.accountId(), "credential.smartcard.reprovision", "credential", credentialId, "SUCCESS");
        var result = new LinkedHashMap<String, Object>();
        result.put("credentialId", credentialId);
        result.put("cardIdentifier", newCardId);
        result.put("fingerprintSha256", fingerprint);
        result.put("revokedOldCardIdentifier", revokedOld);
        result.put("status", "ACTIVE");
        return result;
    }

    /** Revokes any ACTIVE smart card credential for the given account and identifier. Returns the revoked identifier, or null. */
    private String revokeActiveCard(String accountId, String cardIdentifier, String actor, String reason) {
        var rows = db.jdbc.queryForList(
            "SELECT s.credential_id, s.card_identifier FROM smart_card_credential s JOIN credential c ON c.id = s.credential_id " +
            "WHERE c.account_id = ? AND s.card_identifier = ? AND s.status = 'ACTIVE' AND c.status = 'ACTIVE'", accountId, cardIdentifier);
        String revoked = null;
        for (var row : rows) {
            String credentialId = row.get("credential_id").toString();
            db.jdbc.update("UPDATE credential SET status = 'REVOKED', revoked_at = ? WHERE id = ?", Database.now(), credentialId);
            db.jdbc.update("UPDATE smart_card_credential SET status = 'REVOKED', revoked_at = ?, revoked_by = ?, revoke_reason = ? WHERE credential_id = ?",
                Database.now(), actor, reason, credentialId);
            db.audit(actor, "credential.smartcard.revoke", "credential", credentialId, "SUCCESS");
            revoked = row.get("card_identifier").toString();
        }
        return revoked;
    }
}
