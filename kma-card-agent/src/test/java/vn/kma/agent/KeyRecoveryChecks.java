package vn.kma.agent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Regression checks for envelopes, blocked PIN recovery, re-keying and
 * persistent snapshots.
 */
public final class KeyRecoveryChecks {
    public static void main(String[] args) throws Exception {
        byte[] salt = new byte[16];
        Arrays.fill(salt, (byte) 7);
        byte[] actual = PinKeyVault.derive("123456".getBytes(StandardCharsets.US_ASCII), salt);
        byte[] reference = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec("123456".toCharArray(), salt, PinKeyVault.ITERATIONS, 128)).getEncoded();
        require(Arrays.equals(reference, actual), "PBKDF2 interoperability");

        var transport = new InMemorySimulatorTransport();
        var card = new CardClient(transport);
        var identity = card.readIdentity();
        var profile = card.provisionProfile(puk(), "member", "Nguyen Van A", "KMA", "2026");
        error("PIN_INVALID", () -> card.readProfile("000000".toCharArray()));
        require(profile.equals(card.readProfile(pin())), "PIN opens profile");

        card.changePin(pin(), "654321".toCharArray());
        error("PIN_INVALID", () -> card.readProfile(pin()));
        require(profile.equals(card.readProfile("654321".toCharArray())), "PIN rotation preserves data");
        require(identity.equals(card.readIdentity()), "PIN rotation preserves RSA and identity");
        for (int i = 0; i < 4; i++)
            error("PIN_INVALID", () -> card.readProfile(pin()));
        error("PIN_BLOCKED", () -> card.readProfile(pin()));
        error("PIN_BLOCKED", () -> card.readProfile("654321".toCharArray()));
        error("PUK_INVALID", () -> card.recoverPin("11111111".toCharArray(), pin()));
        card.recoverPin(puk(), "456789".toCharArray());
        require(profile.equals(card.readProfile("456789".toCharArray())),
                "PUK recovers blocked PIN without erasing data");
        require(identity.equals(card.readIdentity()), "recovery preserves RSA and identity");

        card.changePuk(puk(), "new-puk-2026-ok!".toCharArray());
        error("PUK_INVALID", () -> card.recoverPin(puk(), pin()));
        card.recoverPin("new-puk-2026-ok!".toCharArray(), pin());
        var output = new ByteArrayOutputStream();
        transport.writeState(new DataOutputStream(output));
        var restored = new InMemorySimulatorTransport();
        restored.readState(new DataInputStream(new ByteArrayInputStream(output.toByteArray())));
        var reloaded = new CardClient(restored);
        require(profile.equals(reloaded.readProfile(pin())), "wrapped keys survive snapshot reload");
        require(identity.equals(reloaded.readIdentity()), "persistent identity unchanged");
        reloaded.recoverPin("new-puk-2026-ok!".toCharArray(), "234567".toCharArray());
        require(profile.equals(reloaded.readProfile("234567".toCharArray())), "recovery envelope survives reload");

        var erased = reloaded.resetCard("new-puk-2026-ok!".toCharArray(), pin(), "next-puk-2026-ok".toCharArray());
        require(!identity.cardIdentifier().equals(erased.cardIdentifier()), "erase rotates identity");
        require(!identity.publicKeySpki().equals(erased.publicKeySpki()), "erase rotates RSA");
        require(!reloaded.readProfile(pin()).provisioned(), "erase removes profile");
        reloaded.recoverPin("next-puk-2026-ok".toCharArray(), "345678".toCharArray());
        checkLegacyMigration();
        System.out.println("KEY RECOVERY CHECKS PASSED");
    }

    private static void checkLegacyMigration() throws Exception {
        byte[] oldKey = "0123456789ABCDEF".getBytes(StandardCharsets.US_ASCII);
        byte[] iv = new byte[16];
        java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        var cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(oldKey, "AES"),
                new javax.crypto.spec.IvParameterSpec(iv));
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(1);
        InMemorySimulatorTransport.writeBytes(out, new byte[16]);
        InMemorySimulatorTransport.writeBytes(out, pair.getPublic().getEncoded());
        InMemorySimulatorTransport.writeBytes(out, pair.getPrivate().getEncoded());
        InMemorySimulatorTransport.writeBytes(out, "654321".getBytes(StandardCharsets.US_ASCII));
        out.writeInt(3);
        out.writeInt(5);
        InMemorySimulatorTransport.writeBytes(out,
                cipher.doFinal("legacy|Legacy User|KMA|2026".getBytes(StandardCharsets.UTF_8)));
        InMemorySimulatorTransport.writeBytes(out, oldKey);
        InMemorySimulatorTransport.writeBytes(out, iv);
        new MockPortraitStore().writeState(out);
        var migrated = new InMemorySimulatorTransport();
        migrated.readState(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        var client = new CardClient(migrated);
        require("Legacy User".equals(client.readProfile("654321".toCharArray()).fullName()),
                "v1 profile survives migration");
        client.recoverPin(puk(), pin());
        require("Legacy User".equals(client.readProfile(pin()).fullName()), "migrated recovery envelope works");
        var rewritten = new ByteArrayOutputStream();
        migrated.writeState(new DataOutputStream(rewritten));
        byte[] updated = rewritten.toByteArray();
        require(new DataInputStream(new ByteArrayInputStream(updated)).readInt() == 2, "migration writes v2 snapshots");
        for (int offset = 0; offset <= updated.length - oldKey.length; offset++) {
            require(!Arrays.equals(updated, offset, offset + oldKey.length, oldKey, 0, oldKey.length),
                    "v2 snapshot must not retain the legacy plaintext DEK");
        }
    }

    private static char[] pin() {
        return "123456".toCharArray();
    }

    private static char[] puk() {
        return "99999999".toCharArray();
    }

    private static void require(boolean value, String name) {
        if (!value)
            throw new AssertionError(name);
    }

    private static void error(String expected, Action action) throws Exception {
        try {
            action.run();
        } catch (CardOperationException e) {
            require(expected.equals(e.getErrorCode()), "Expected " + expected + ", got " + e.getErrorCode());
            return;
        }
        throw new AssertionError("Expected " + expected);
    }

    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }
}
