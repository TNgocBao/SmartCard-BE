package kma.idp.card;

import javacard.framework.APDU;
import javacard.framework.Applet;
import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.JCSystem;
import javacard.framework.OwnerPIN;
import javacard.framework.Util;
import javacard.security.KeyBuilder;
import javacard.security.KeyPair;
import javacard.security.RandomData;
import javacard.security.RSAPublicKey;
import javacard.security.Signature;
import javacardx.crypto.Cipher;

/**
 * PIN/PUK envelope protocol v2. Do not deploy a lab PIN or unverified firmware
 * on production cards.
 */
public final class IdentityApplet extends Applet {
    private final RandomData random = RandomData.getInstance(RandomData.ALG_SECURE_RANDOM);
    private final PortraitStore portraits;
    private KeyPair keys;
    private final KeyPair firstKeys;
    private final KeyPair secondKeys;
    private final Signature signer;
    private final OwnerPIN pin;
    private final OwnerPIN adminPuk;
    private final PinKeyVault vault;
    private final Cipher profileCipher;
    private final byte[] profile;
    private final byte[] profileIv;
    private final byte[] profileBackup;
    private final byte[] profileIvBackup;
    private boolean profileSlot;
    private short profileLength;
    private final byte[] cardId;
    private final byte[] work;

    private IdentityApplet() {
        firstKeys = new KeyPair(KeyPair.ALG_RSA_CRT, KeyBuilder.LENGTH_RSA_2048);
        secondKeys = new KeyPair(KeyPair.ALG_RSA_CRT, KeyBuilder.LENGTH_RSA_2048);
        keys = firstKeys;
        keys.genKeyPair();
        signer = Signature.getInstance(Signature.ALG_RSA_SHA_256_PKCS1, false);
        pin = new OwnerPIN((byte) 5, (byte) 12);
        byte[] initial = { (byte) '1', (byte) '2', (byte) '3', (byte) '4', (byte) '5', (byte) '6' };
        pin.update(initial, (short) 0, (byte) initial.length);
        adminPuk = new OwnerPIN((byte) 5, (byte) 16);
        byte[] initialPuk = { (byte) '9', (byte) '9', (byte) '9', (byte) '9', (byte) '9', (byte) '9', (byte) '9',
                (byte) '9' };
        adminPuk.update(initialPuk, (short) 0, (byte) initialPuk.length);
        vault = new PinKeyVault();
        profileCipher = Cipher.getInstance(Cipher.ALG_AES_BLOCK_128_CBC_NOPAD, false);
        profile = new byte[256];
        profileIv = new byte[16];
        profileBackup = new byte[256];
        profileIvBackup = new byte[16];
        cardId = new byte[16];
        random.generateData(cardId, (short) 0, (short) 16);
        work = JCSystem.makeTransientByteArray((short) 256, JCSystem.CLEAR_ON_DESELECT);
        portraits = new PortraitStore();
        vault.initialize(initial, (short) 0, (byte) initial.length, initialPuk, (short) 0, (byte) initialPuk.length);
        register();
    }

    public static void install(byte[] b, short offset, byte length) {
        new IdentityApplet();
    }

    public void deselect() {
        portraits.abort();
        vault.close();
        pin.reset();
        adminPuk.reset();
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            portraits.abort();
            vault.close();
            pin.reset();
            adminPuk.reset();
            return;
        }
        byte[] buffer = apdu.getBuffer();
        if (buffer[ISO7816.OFFSET_CLA] != (byte) 0x80)
            ISOException.throwIt(ISO7816.SW_CLA_NOT_SUPPORTED);
        if (buffer[ISO7816.OFFSET_P1] != 0 || buffer[ISO7816.OFFSET_P2] != 0)
            ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        short length;
        switch (buffer[ISO7816.OFFSET_INS]) {
        case (byte) 0x58:
            portraits.abort();
            vault.close();
            pin.reset();
            adminPuk.reset();
            break;
        case (byte) 0x56:
            work[0] = 2;
            send(apdu, (short) 1);
            break;
        case (byte) 0x10:
            apdu.setOutgoing();
            apdu.setOutgoingLength((short) 16);
            apdu.sendBytesLong(cardId, (short) 0, (short) 16);
            break;
        case (byte) 0x20:
            length = ((RSAPublicKey) keys.getPublic()).getModulus(work, (short) 0);
            send(apdu, length);
            break;
        case (byte) 0x21:
            length = ((RSAPublicKey) keys.getPublic()).getExponent(work, (short) 0);
            send(apdu, length);
            break;
        case (byte) 0x40:
            length = receive(apdu);
            if (length < 6 || length > 12)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            vault.close();
            if (!pin.check(work, (short) 0, (byte) length))
                ISOException.throwIt((short) (0x63C0 | pin.getTriesRemaining()));
            vault.unlock(work, (short) 0, (byte) length, false);
            Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
            break;
        case (byte) 0x42:
            if (!pin.isValidated())
                ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            length = receive(apdu);
            if (length < 6 || length > 12)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            for (short i = 0; i < length; i++)
                if (work[i] < '0' || work[i] > '9')
                    ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            vault.stage(work, (short) 0, (byte) length, (byte) 1);
            JCSystem.beginTransaction();
            pin.update(work, (short) 0, (byte) length);
            vault.apply(false);
            JCSystem.commitTransaction();
            pin.reset();
            vault.close();
            Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
            break;
        case (byte) 0x46:
            if (!adminPuk.isValidated())
                ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            length = receive(apdu);
            validatePin(work, (short) 0, length);
            vault.stage(work, (short) 0, (byte) length, (byte) 1);
            JCSystem.beginTransaction();
            pin.update(work, (short) 0, (byte) length);
            vault.apply(false);
            JCSystem.commitTransaction();
            pin.resetAndUnblock();
            adminPuk.reset();
            vault.close();
            Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
            break;
        case (byte) 0x48:
            if (!adminPuk.isValidated())
                ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            length = receive(apdu);
            validatePuk(work, (short) 0, length);
            vault.stage(work, (short) 0, (byte) length, (byte) 2);
            JCSystem.beginTransaction();
            adminPuk.update(work, (short) 0, (byte) length);
            vault.apply(true);
            JCSystem.commitTransaction();
            adminPuk.reset();
            vault.close();
            Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
            break;
        case (byte) 0x44:
            length = receive(apdu);
            if (length < 8 || length > 16)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            vault.close();
            if (!adminPuk.check(work, (short) 0, (byte) length))
                ISOException.throwIt((short) (0x63C0 | adminPuk.getTriesRemaining()));
            vault.unlock(work, (short) 0, (byte) length, true);
            Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
            break;
        case (byte) 0x60:
            send(apdu, portraits.info(work));
            break;
        case (byte) 0x62:
            if (!adminPuk.isValidated())
                ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            length = receive(apdu);
            portraits.begin(work, length);
            adminPuk.reset();
            break;
        case (byte) 0x64:
            length = receive(apdu);
            portraits.write(work, length, vault.key(), profileCipher);
            break;
        case (byte) 0x66:
            portraits.commit(vault.key(), profileCipher);
            break;
        case (byte) 0x68:
            length = receive(apdu);
            if (length != 4)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            short offset = Util.getShort(work, (short) 0), count = Util.getShort(work, (short) 2);
            send(apdu, portraits.read(offset, count, work, vault.key(), profileCipher));
            break;
        case (byte) 0x50:
            if (!adminPuk.isValidated())
                ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            length = receive(apdu);
            if (length < 16)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            short pinLength = (short) (work[0] & 0xff);
            if (pinLength > 12 || (short) (pinLength + 2) >= length)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            short pukOffset = (short) (pinLength + 2);
            short pukLength = (short) (work[(short) (pukOffset - 1)] & 0xff);
            if ((short) (pukOffset + pukLength) != length)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            validatePin(work, (short) 1, pinLength);
            validatePuk(work, pukOffset, pukLength);
            // Prepare replacements before atomically retiring the old card state.
            KeyPair nextKeys = keys == firstKeys ? secondKeys : firstKeys;
            nextKeys.genKeyPair();
            random.generateData(work, (short) 224, (short) 16);
            vault.prepareReset(work, (short) 1, (byte) pinLength, work, pukOffset, (byte) pukLength);
            JCSystem.beginTransaction();
            profileLength = 0;
            portraits.retire();
            vault.applyReset();
            pin.update(work, (short) 1, (byte) pinLength);
            adminPuk.update(work, pukOffset, (byte) pukLength);
            Util.arrayCopy(work, (short) 224, cardId, (short) 0, (short) 16);
            keys = nextKeys;
            JCSystem.commitTransaction();
            KeyPair oldKeys = keys == firstKeys ? secondKeys : firstKeys;
            oldKeys.getPrivate().clearKey();
            oldKeys.getPublic().clearKey();
            pin.resetAndUnblock();
            adminPuk.resetAndUnblock();
            vault.close();
            portraits.clear();
            Util.arrayFillNonAtomic(profile, (short) 0, (short) profile.length, (byte) 0);
            Util.arrayFillNonAtomic(profileBackup, (short) 0, (short) profileBackup.length, (byte) 0);
            Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
            break;
        case (byte) 0x52:
            if (portraits.length() > 0)
                ISOException.throwIt((short) 0x6985);
            if (!adminPuk.isValidated())
                ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            adminPuk.reset();
            length = receive(apdu);
            if (length < 1 || length > 240)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            short padded = (short) ((length / 16 + 1) * 16);
            Util.arrayFillNonAtomic(work, length, (short) (padded - length), (byte) (padded - length));
            byte[] nextProfile = profileSlot ? profile : profileBackup;
            byte[] nextIv = profileSlot ? profileIv : profileIvBackup;
            random.generateData(nextIv, (short) 0, (short) 16);
            profileCipher.init(vault.key(), Cipher.MODE_ENCRYPT, nextIv, (short) 0, (short) 16);
            short encryptedLength = profileCipher.doFinal(work, (short) 0, padded, nextProfile, (short) 0);
            JCSystem.beginTransaction();
            profileLength = encryptedLength;
            profileSlot = !profileSlot;
            JCSystem.commitTransaction();
            Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
            break;
        case (byte) 0x54:
            vault.key();
            if (portraits.length() > 0) {
                send(apdu, portraits.profile(work, vault.key(), profileCipher));
                break;
            }
            if (profileLength == 0) {
                apdu.setOutgoing();
                apdu.setOutgoingLength((short) 0);
                break;
            }
            byte[] currentProfile = profileSlot ? profileBackup : profile;
            byte[] currentIv = profileSlot ? profileIvBackup : profileIv;
            profileCipher.init(vault.key(), Cipher.MODE_DECRYPT, currentIv, (short) 0, (short) 16);
            length = profileCipher.doFinal(currentProfile, (short) 0, profileLength, work, (short) 0);
            byte padding = work[(short) (length - 1)];
            if (padding < 1 || padding > 16)
                ISOException.throwIt(ISO7816.SW_DATA_INVALID);
            length = (short) (length - padding);
            send(apdu, length);
            break;
        case (byte) 0x30:
            if (!pin.isValidated())
                ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            length = receive(apdu);
            if (length < 32 || length > 100)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            signer.init(keys.getPrivate(), Signature.MODE_SIGN);
            // update before writing signature into the same temporary buffer.
            signer.update(work, (short) 0, length);
            length = signer.sign(work, (short) 0, (short) 0, work, (short) 0);
            pin.reset();
            vault.close();
            send(apdu, length);
            break;
        default:
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    private static void validatePin(byte[] data, short offset, short length) {
        if (length < 6 || length > 12)
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        for (short i = 0; i < length; i++) {
            byte value = data[(short) (offset + i)];
            if (value < '0' || value > '9')
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
    }

    private static void validatePuk(byte[] data, short offset, short length) {
        if (length < 8 || length > 16)
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        for (short i = 0; i < length; i++) {
            byte value = data[(short) (offset + i)];
            if (value < 0x21 || value > 0x7e)
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
    }

    private short receive(APDU apdu) {
        short read = apdu.setIncomingAndReceive(), total = 0;
        short incoming = apdu.getIncomingLength();
        if (incoming > 240)
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        while (read > 0) {
            if ((short) (total + read) > 240)
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            Util.arrayCopyNonAtomic(apdu.getBuffer(), apdu.getOffsetCdata(), work, total, read);
            total += read;
            read = apdu.receiveBytes(apdu.getOffsetCdata());
        }
        if (total != incoming)
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        return total;
    }

    private void send(APDU apdu, short length) {
        apdu.setOutgoing();
        apdu.setOutgoingLength(length);
        apdu.sendBytesLong(work, (short) 0, length);
    }
}
