package vn.kma.agent;

import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/**
 * Destructive lifecycle checks: only for the new card created by
 * test-oracle.ps1.
 */
public final class OracleAppletChecks {
    public static void main(String[] args) throws Exception {
        if (args.length != 3 || !args[0].equals("--isolated-verification")
                || !Set.of("write", "read").contains(args[1]))
            throw new IllegalArgumentException("Use test-oracle.ps1; never target an existing card");
        var card = new CardClient(new SimulatorTransport("127.0.0.1", 19025, 5000));
        Path expected = Path.of(args[2]);
        if (args[1].equals("write")) {
            CardFlowChecks.run(card);
            for (int index = 0; index < 4; index++) {
                byte[] jpeg = PortraitChecks.picture(150, 200, index * 1000);
                if (jpeg.length > 8192)
                    throw new AssertionError("Verification JPEG too large");
                card.provisionProfile("99999999".toCharArray(), "ORACLE_TEST", "Oracle Test", "KMA", "2026",
                        Base64.getEncoder().encodeToString(jpeg), null);
                if (!Arrays.equals(jpeg,
                        Base64.getDecoder().decode(card.readProfile("123456".toCharArray()).photoBase64())))
                    throw new AssertionError("Oracle JPEG bytes differ after replacement");
            }
            var before = card.readProfile("123456".toCharArray());
            card.changePin("123456".toCharArray(), "654321".toCharArray());
            if (!before.equals(card.readProfile("654321".toCharArray())))
                throw new AssertionError("Changing PIN lost encrypted data");
            card.recoverPin("99999999".toCharArray(), "123456".toCharArray());
            if (!before.equals(card.readProfile("123456".toCharArray())))
                throw new AssertionError("PUK recovery lost encrypted data");
            var properties = new Properties();
            properties.put("cardId", card.readIdentity().cardIdentifier());
            properties.put("jpegHash", hash(before.photoBase64()));
            try (var output = Files.newOutputStream(expected, StandardOpenOption.CREATE_NEW)) {
                properties.store(output, "Disposable Oracle verification; no private key or PIN");
            }
            System.out.println("ORACLE APPLET WRITE PASS: lifecycle, RSA, PIN/PUK, profile, four JPEG replacements");
        } else {
            var properties = new Properties();
            try (var input = Files.newInputStream(expected)) {
                properties.load(input);
            }
            var profile = card.readProfile("123456".toCharArray());
            if (!properties.getProperty("cardId").equals(card.readIdentity().cardIdentifier())
                    || !properties.getProperty("jpegHash").equals(hash(profile.photoBase64()))
                    || !profile.userCode().equals("ORACLE_TEST"))
                throw new AssertionError("Oracle persistent state differs after simulator restart");
            System.out.println("ORACLE APPLET RESTART PASS: identity, profile and JPEG SHA-256 match");
        }
    }

    private static String hash(String photo) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(photo)));
    }
}
