package kma.idp.card;

import javacard.framework.JCSystem;
import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.Util;
import javacard.security.AESKey;
import javacard.security.HMACKey;
import javacard.security.KeyBuilder;
import javacard.security.RandomData;
import javacard.security.Signature;
import javacardx.crypto.AEADCipher;
import javacardx.crypto.Cipher;

/** Persistent PIN/PUK envelopes; plaintext DEK and KDF state are transient. */
final class PinKeyVault {
    private static final short ITERATIONS = 4096;
    private static final short ENVELOPE_SIZE = 60;
    private final byte[] pinEnvelope = new byte[ENVELOPE_SIZE];
    private final byte[] pukEnvelope = new byte[ENVELOPE_SIZE];
    private final byte[] stage = JCSystem.makeTransientByteArray(ENVELOPE_SIZE, JCSystem.CLEAR_ON_DESELECT);
    private final byte[] resetStage = JCSystem.makeTransientByteArray((short) 120, JCSystem.CLEAR_ON_DESELECT);
    private final byte[] scratch = JCSystem.makeTransientByteArray((short) 112, JCSystem.CLEAR_ON_DESELECT);
    private final AESKey dataKey = (AESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_AES_TRANSIENT_DESELECT,
            KeyBuilder.LENGTH_AES_128, false);
    private final AESKey wrappingKey = (AESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_AES_TRANSIENT_DESELECT,
            KeyBuilder.LENGTH_AES_128, false);
    private final HMACKey passwordKey = (HMACKey) KeyBuilder.buildKey(KeyBuilder.TYPE_HMAC_TRANSIENT_DESELECT,
            (short) 512, false); // Capacity in bits: one SHA-256 block, not the 64-byte constant.
    private final Signature hmac = Signature.getInstance(Signature.ALG_HMAC_SHA_256, false);
    private final AEADCipher wrapper = (AEADCipher) Cipher.getInstance(AEADCipher.ALG_AES_GCM, false);
    private final RandomData random = RandomData.getInstance(RandomData.ALG_SECURE_RANDOM);

    AESKey key() {
        if (!dataKey.isInitialized())
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        return dataKey;
    }

    void initialize(byte[] pin, short pinOffset, byte pinLength, byte[] puk, short pukOffset, byte pukLength) {
        prepareReset(pin, pinOffset, pinLength, puk, pukOffset, pukLength);
        applyReset();
        close();
    }

    void prepareReset(byte[] pin, short pinOffset, byte pinLength, byte[] puk, short pukOffset, byte pukLength) {
        random.generateData(scratch, (short) 80, (short) 16);
        dataKey.setKey(scratch, (short) 80);
        Util.arrayFillNonAtomic(scratch, (short) 80, (short) 16, (byte) 0);
        stage(pin, pinOffset, pinLength, (byte) 1);
        Util.arrayCopyNonAtomic(stage, (short) 0, resetStage, (short) 0, ENVELOPE_SIZE);
        stage(puk, pukOffset, pukLength, (byte) 2);
        Util.arrayCopyNonAtomic(stage, (short) 0, resetStage, ENVELOPE_SIZE, ENVELOPE_SIZE);
    }

    void applyReset() {
        Util.arrayCopy(resetStage, (short) 0, pinEnvelope, (short) 0, ENVELOPE_SIZE);
        Util.arrayCopy(resetStage, ENVELOPE_SIZE, pukEnvelope, (short) 0, ENVELOPE_SIZE);
        Util.arrayFillNonAtomic(resetStage, (short) 0, (short) resetStage.length, (byte) 0);
    }

    void unlock(byte[] secret, short offset, byte length, boolean recovery) {
        close();
        byte[] envelope = recovery ? pukEnvelope : pinEnvelope;
        derive(secret, offset, length, envelope);
        try {
            // GCM is an online AEAD mode. The eight-argument init is for offline
            // modes such as CCM and throws INVALID_INIT on Oracle for AES-GCM.
            wrapper.init(wrappingKey, Cipher.MODE_DECRYPT, envelope, (short) 16, (short) 12);
            scratch[96] = recovery ? (byte) 2 : (byte) 1;
            wrapper.updateAAD(scratch, (short) 96, (short) 1);
            wrapper.doFinal(envelope, (short) 28, (short) 16, scratch, (short) 80);
            if (!wrapper.verifyTag(envelope, (short) 44, (short) 16, (short) 16)) {
                ISOException.throwIt(ISO7816.SW_DATA_INVALID);
            }
            dataKey.setKey(scratch, (short) 80);
        } finally {
            wipeDerivation();
        }
    }

    void stage(byte[] secret, short offset, byte length, byte kind) {
        key();
        random.generateData(stage, (short) 0, (short) 28);
        derive(secret, offset, length, stage);
        try {
            wrapper.init(wrappingKey, Cipher.MODE_ENCRYPT, stage, (short) 16, (short) 12);
            scratch[96] = kind;
            wrapper.updateAAD(scratch, (short) 96, (short) 1);
            dataKey.getKey(scratch, (short) 80);
            wrapper.doFinal(scratch, (short) 80, (short) 16, stage, (short) 28);
            wrapper.retrieveTag(stage, (short) 44, (short) 16);
        } finally {
            wipeDerivation();
        }
    }

    /** Caller includes this copy and OwnerPIN.update in the same transaction. */
    void apply(boolean recovery) {
        Util.arrayCopy(stage, (short) 0, recovery ? pukEnvelope : pinEnvelope, (short) 0, ENVELOPE_SIZE);
        Util.arrayFillNonAtomic(stage, (short) 0, ENVELOPE_SIZE, (byte) 0);
    }

    private void derive(byte[] secret, short offset, byte length, byte[] envelope) {
        passwordKey.setKey(secret, offset, (short) (length & 0xff));
        Util.arrayCopyNonAtomic(envelope, (short) 0, scratch, (short) 0, (short) 16);
        Util.arrayFillNonAtomic(scratch, (short) 16, (short) 4, (byte) 0);
        scratch[19] = 1;
        hmac.init(passwordKey, Signature.MODE_SIGN);
        hmac.sign(scratch, (short) 0, (short) 20, scratch, (short) 32);
        Util.arrayCopyNonAtomic(scratch, (short) 32, scratch, (short) 64, (short) 16);
        for (short round = 1; round < ITERATIONS; round++) {
            hmac.init(passwordKey, Signature.MODE_SIGN);
            hmac.sign(scratch, (short) 32, (short) 32, scratch, (short) 0);
            Util.arrayCopyNonAtomic(scratch, (short) 0, scratch, (short) 32, (short) 32);
            for (short i = 0; i < 16; i++)
                scratch[(short) (64 + i)] ^= scratch[i];
        }
        wrappingKey.setKey(scratch, (short) 64);
    }

    private void wipeDerivation() {
        passwordKey.clearKey();
        wrappingKey.clearKey();
        Util.arrayFillNonAtomic(scratch, (short) 0, (short) scratch.length, (byte) 0);
    }

    void close() {
        dataKey.clearKey();
        Util.arrayFillNonAtomic(resetStage, (short) 0, (short) resetStage.length, (byte) 0);
        wipeDerivation();
        Util.arrayFillNonAtomic(stage, (short) 0, ENVELOPE_SIZE, (byte) 0);
    }
}
