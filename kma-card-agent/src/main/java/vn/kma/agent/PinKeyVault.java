package vn.kma.agent;

import java.io.DataInput;
import java.io.DataOutput;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * MOCK counterpart of the on-card vault. Persistent state contains only wrapped
 * DEKs.
 */
final class PinKeyVault {
    static final int ITERATIONS = 4096;
    private static final int ENVELOPE_SIZE = 60;
    private final SecureRandom random = new SecureRandom();
    private byte[] pinEnvelope;
    private byte[] pukEnvelope;
    private byte[] unlockedKey;

    PinKeyVault(byte[] pin, byte[] puk) {
        byte[] key = new byte[16];
        random.nextBytes(key);
        initialize(key, pin, puk);
        Arrays.fill(key, (byte) 0);
    }

    void initialize(byte[] key, byte[] pin, byte[] puk) {
        close();
        pinEnvelope = wrap(key, pin, (byte) 1);
        pukEnvelope = wrap(key, puk, (byte) 2);
    }

    boolean unlock(byte[] secret, boolean recovery) {
        close();
        byte[] envelope = recovery ? pukEnvelope : pinEnvelope;
        byte[] kek = derive(secret, Arrays.copyOf(envelope, 16));
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(kek, "AES"),
                    new GCMParameterSpec(128, envelope, 16, 12));
            cipher.updateAAD(new byte[] { recovery ? (byte) 2 : (byte) 1 });
            unlockedKey = cipher.doFinal(envelope, 28, 32);
            return true;
        } catch (AEADBadTagException e) {
            return false;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot open key envelope", e);
        } finally {
            Arrays.fill(kek, (byte) 0);
        }
    }

    void changePin(byte[] secret) {
        pinEnvelope = wrap(key(), secret, (byte) 1);
    }

    void changePuk(byte[] secret) {
        pukEnvelope = wrap(key(), secret, (byte) 2);
    }

    boolean isUnlocked() {
        return unlockedKey != null;
    }

    byte[] key() {
        if (!isUnlocked())
            throw new IllegalStateException("Card key is locked");
        return unlockedKey;
    }

    void close() {
        if (unlockedKey != null)
            Arrays.fill(unlockedKey, (byte) 0);
        unlockedKey = null;
    }

    private byte[] wrap(byte[] key, byte[] secret, byte kind) {
        byte[] result = new byte[ENVELOPE_SIZE];
        random.nextBytes(result);
        byte[] kek = derive(secret, Arrays.copyOf(result, 16));
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(kek, "AES"), new GCMParameterSpec(128, result, 16, 12));
            cipher.updateAAD(new byte[] { kind });
            byte[] encrypted = cipher.doFinal(key);
            System.arraycopy(encrypted, 0, result, 28, encrypted.length);
            return result;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot wrap card key", e);
        } finally {
            Arrays.fill(kek, (byte) 0);
        }
    }

    /**
     * PBKDF2-HMAC-SHA256, block 1, 128-bit output; identical byte encoding on Java
     * Card.
     */
    static byte[] derive(byte[] secret, byte[] salt) {
        byte[] block = Arrays.copyOf(salt, 20);
        block[19] = 1;
        byte[] value = null;
        byte[] result = null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            value = mac.doFinal(block);
            result = value.clone();
            for (int round = 1; round < ITERATIONS; round++) {
                byte[] next = mac.doFinal(value);
                Arrays.fill(value, (byte) 0);
                value = next;
                for (int i = 0; i < result.length; i++)
                    result[i] ^= value[i];
            }
            return Arrays.copyOf(result, 16);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot derive wrapping key", e);
        } finally {
            Arrays.fill(block, (byte) 0);
            if (value != null)
                Arrays.fill(value, (byte) 0);
            if (result != null)
                Arrays.fill(result, (byte) 0);
        }
    }

    void writeState(DataOutput out) throws Exception {
        out.write(pinEnvelope);
        out.write(pukEnvelope);
    }

    void readState(DataInput in) throws Exception {
        close();
        pinEnvelope = new byte[ENVELOPE_SIZE];
        pukEnvelope = new byte[ENVELOPE_SIZE];
        in.readFully(pinEnvelope);
        in.readFully(pukEnvelope);
    }
}
