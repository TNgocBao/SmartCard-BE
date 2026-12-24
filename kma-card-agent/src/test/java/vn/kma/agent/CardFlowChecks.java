package vn.kma.agent;

import java.security.KeyFactory;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** Standalone regression check for the mock agent's card flow. */
public final class CardFlowChecks {
    public static void main(String[] args) throws Exception {
        var card = new CardClient(new InMemorySimulatorTransport());
        var identity = card.readIdentity();
        require(!card.readProfile("123456".toCharArray()).provisioned(), "new card should have no profile");
        try {
            card.provisionProfile("11111111".toCharArray(), "U01", "Demo User", "KMA", "2026");
            throw new AssertionError("wrong PUK accepted");
        } catch (CardOperationException expected) {
            require(expected.getHttpStatus() == 401, "wrong PUK response");
        }
        card.provisionProfile("99999999".toCharArray(), "U01", "Demo User", "KMA", "2026");
        require("Demo User".equals(card.readProfile("123456".toCharArray()).fullName()), "profile round trip");
        byte[] challenge = new byte[32];
        new SecureRandom().nextBytes(challenge);
        String payload = Base64.getEncoder().encodeToString(challenge);
        try {
            card.signChallenge(payload, "000000".toCharArray());
            throw new AssertionError("wrong PIN accepted");
        } catch (CardOperationException expected) {
            require(expected.getHttpStatus() == 401, "wrong PIN response");
        }
        byte[] signature = Base64.getDecoder().decode(card.signChallenge(payload, "123456".toCharArray()));
        var key = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(identity.publicKeySpki())));
        var verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(key);
        verifier.update(challenge);
        require(verifier.verify(signature), "RSA signature");
        card.changePin("123456".toCharArray(), "654321".toCharArray());
        card.signChallenge(payload, "654321".toCharArray());
        try {
            card.provisionProfile("99999999".toCharArray(), "U01", "X".repeat(241), "KMA", "2026");
            throw new AssertionError("oversized profile accepted");
        } catch (CardOperationException expected) {
            require("PROFILE_TOO_LARGE".equals(expected.getErrorCode()), "oversized profile response");
        }
        require("Demo User".equals(card.readProfile("654321".toCharArray()).fullName()),
                "invalid write changed profile");
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                card.signChallenge(payload, "000000".toCharArray());
                throw new AssertionError("wrong PIN accepted");
            } catch (CardOperationException expected) {
                require(expected.getHttpStatus() >= 400, "wrong PIN status");
            }
        }
        try {
            card.signChallenge(payload, "654321".toCharArray());
            throw new AssertionError("blocked PIN accepted");
        } catch (CardOperationException expected) {
            require(expected.getStatusWord() == 0x6983, "blocked PIN response");
        }
        var reset = card.resetCard("99999999".toCharArray(), "123456".toCharArray());
        require(!identity.cardIdentifier().equals(reset.cardIdentifier()), "reset retained identity");
        require(!identity.publicKeySpki().equals(reset.publicKeySpki()), "reset retained RSA key");
        require(!card.readProfile("123456".toCharArray()).provisioned(), "reset retained profile");
        card.signChallenge(payload, "123456".toCharArray());
        System.out.println("CARD FLOW CHECKS PASSED");
    }

    private static void require(boolean condition, String message) {
        if (!condition)
            throw new AssertionError(message);
    }
}
