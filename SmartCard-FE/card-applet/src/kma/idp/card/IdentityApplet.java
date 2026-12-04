package kma.idp.card;

import javacard.framework.*;
import javacard.security.*;
import javacardx.crypto.Cipher;

/** Lab protocol v1. Do not deploy a lab PIN or unverified firmware on production cards. */
public final class IdentityApplet extends Applet {
    private final PortraitStore portraits;
    private final KeyPair keys;
    private final Signature signer;
    private final OwnerPIN pin;
    private final OwnerPIN adminPuk;
    private final AESKey profileKey;
    private final Cipher profileCipher;
    private final RandomData random;
    private final byte[] profile;
    private final byte[] profileIv;
    private final byte[] profileBackup;
    private final byte[] profileIvBackup;
    private boolean profileSlot;
    private short profileLength;
    private final byte[] cardId;
    private final byte[] work;

    private IdentityApplet() {
        keys = new KeyPair(KeyPair.ALG_RSA_CRT, KeyBuilder.LENGTH_RSA_2048);
        keys.genKeyPair();
        signer = Signature.getInstance(Signature.ALG_RSA_SHA_256_PKCS1, false);
        random = RandomData.getInstance(RandomData.ALG_KEYGENERATION, false);
        pin = new OwnerPIN((byte) 5, (byte) 12);
        byte[] initial = {
            (byte) '1', (byte) '2', (byte) '3', (byte) '4', (byte) '5', (byte) '6'
        };
        pin.update(initial, (short) 0, (byte) initial.length);
        adminPuk = new OwnerPIN((byte) 5, (byte) 16);
        byte[] initialPuk = {
            (byte) '9', (byte) '9', (byte) '9', (byte) '9',
            (byte) '9', (byte) '9', (byte) '9', (byte) '9'
        };
        adminPuk.update(initialPuk, (short) 0, (byte) initialPuk.length);
        profileKey = (AESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_AES, KeyBuilder.LENGTH_AES_128, false);
        byte[] keyBytes = JCSystem.makeTransientByteArray((short) 16, JCSystem.CLEAR_ON_DESELECT);
        random.nextBytes(keyBytes, (short) 0, (short) 16);
        profileKey.setKey(keyBytes, (short) 0);
        Util.arrayFillNonAtomic(keyBytes, (short) 0, (short) 16, (byte) 0);
        profileCipher = Cipher.getInstance(Cipher.ALG_AES_BLOCK_128_CBC_NOPAD, false);
        profile = new byte[256];
        profileIv = new byte[16];
        profileBackup = new byte[256];
        profileIvBackup = new byte[16];
        cardId = new byte[16];
        random.nextBytes(cardId, (short) 0, (short) 16);
        work = JCSystem.makeTransientByteArray((short) 256, JCSystem.CLEAR_ON_DESELECT);
        portraits = new PortraitStore();
        register();
    }

    public static void install(byte[] b, short offset, byte length) {
        new IdentityApplet();
    }

    public void deselect() {
        portraits.abort();
        pin.reset();
        adminPuk.reset();
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            portraits.abort();
            return;
        }
        byte[] buffer = apdu.getBuffer();
        if (buffer[ISO7816.OFFSET_CLA] != (byte) 0x80) {
            ISOException.throwIt(ISO7816.SW_CLA_NOT_SUPPORTED);
        }
        if (buffer[ISO7816.OFFSET_P1] != 0 || buffer[ISO7816.OFFSET_P2] != 0) {
            ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        }
        short length;
        switch (buffer[ISO7816.OFFSET_INS]) {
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
                if (length < 6 || length > 12) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                if (!pin.check(work, (short) 0, (byte) length)) {
                    ISOException.throwIt((short) (0x63C0 | pin.getTriesRemaining()));
                }
                Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
                break;
            case (byte) 0x42:
                if (!pin.isValidated()) ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
                length = receive(apdu);
                if (length < 6 || length > 12) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                for (short i = 0; i < length; i++) {
                    if (work[i] < '0' || work[i] > '9') ISOException.throwIt(ISO7816.SW_WRONG_DATA);
                }
                pin.update(work, (short) 0, (byte) length);
                pin.reset();
                Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
                break;
            case (byte) 0x44:
                length = receive(apdu);
                if (length < 8 || length > 16) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                if (!adminPuk.check(work, (short) 0, (byte) length)) {
                    ISOException.throwIt((short) (0x63C0 | adminPuk.getTriesRemaining()));
                }
                Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
                break;
            case (byte) 0x60:
                send(apdu, portraits.info(work));
                break;
            case (byte) 0x62:
                if (!adminPuk.isValidated()) ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
                length = receive(apdu);
                portraits.begin(work, length);
                adminPuk.reset();
                break;
            case (byte) 0x64:
                length = receive(apdu);
                portraits.write(work, length);
                break;
            case (byte) 0x66:
                portraits.commit(profileKey, profileCipher);
                break;
            case (byte) 0x68:
                length = receive(apdu);
                if (length != 4) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                short offset = Util.getShort(work, (short) 0), count = Util.getShort(work, (short) 2);
                send(apdu, portraits.read(offset, count, work, profileKey, profileCipher));
                Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
                break;
            case (byte) 0x50:
                if (!adminPuk.isValidated()) ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
                length = receive(apdu);
                if (length < 6 || length > 12) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                for (short k = 0; k < length; k++) {
                    if (work[k] < '0' || work[k] > '9') ISOException.throwIt(ISO7816.SW_WRONG_DATA);
                }
                pin.update(work, (short) 0, (byte) length);
                pin.resetAndUnblock();
                portraits.clear();
                profileLength = 0;
                keys.genKeyPair();
                random.nextBytes(cardId, (short) 0, (short) 16);
                random.nextBytes(work, (short) 0, (short) 16);
                profileKey.setKey(work, (short) 0);
                adminPuk.reset();
                Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
                break;
            case (byte) 0x52:
                if (portraits.length() > 0) ISOException.throwIt((short) 0x6985);
                if (!adminPuk.isValidated()) ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
                adminPuk.reset();
                length = receive(apdu);
                if (length < 1 || length > 240) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                short padded = (short) ((length / 16 + 1) * 16);
                Util.arrayFillNonAtomic(work, length, (short) (padded - length), (byte) (padded - length));
                byte[] nextProfile = profileSlot ? profile : profileBackup;
                byte[] nextIv = profileSlot ? profileIv : profileIvBackup;
                random.nextBytes(nextIv, (short) 0, (short) 16);
                profileCipher.init(profileKey, Cipher.MODE_ENCRYPT, nextIv, (short) 0, (short) 16);
                short encryptedLength = profileCipher.doFinal(work, (short) 0, padded, nextProfile, (short) 0);
                JCSystem.beginTransaction();
                profileLength = encryptedLength;
                profileSlot = !profileSlot;
                JCSystem.commitTransaction();
                Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
                break;
            case (byte) 0x54:
                if (portraits.length() > 0) {
                    send(apdu, portraits.profile(work, profileKey, profileCipher));
                    Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
                    break;
                }
                if (profileLength == 0) {
                    apdu.setOutgoing();
                    apdu.setOutgoingLength((short) 0);
                    break;
                }
                byte[] currentProfile = profileSlot ? profileBackup : profile;
                byte[] currentIv = profileSlot ? profileIvBackup : profileIv;
                profileCipher.init(profileKey, Cipher.MODE_DECRYPT, currentIv, (short) 0, (short) 16);
                length = profileCipher.doFinal(currentProfile, (short) 0, profileLength, work, (short) 0);
                byte padding = work[(short) (length - 1)];
                if (padding < 1 || padding > 16) ISOException.throwIt(ISO7816.SW_DATA_INVALID);
                length = (short) (length - padding);
                send(apdu, length);
                Util.arrayFillNonAtomic(work, (short) 0, (short) 256, (byte) 0);
                break;
            case (byte) 0x30:
                if (!pin.isValidated()) ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
                length = receive(apdu);
                if (length < 32 || length > 100) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                signer.init(keys.getPrivate(), Signature.MODE_SIGN);
                // update before writing signature into the same temporary buffer.
                signer.update(work, (short) 0, length);
                length = signer.sign(work, (short) 0, (short) 0, work, (short) 0);
                pin.reset();
                send(apdu, length);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    private short receive(APDU apdu) {
        short read = apdu.setIncomingAndReceive(), total = 0;
        short incoming = apdu.getIncomingLength();
        if (incoming > 240) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        while (read > 0) {
            if ((short) (total + read) > 240) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            Util.arrayCopyNonAtomic(apdu.getBuffer(), apdu.getOffsetCdata(), work, total, read);
            total += read;
            read = apdu.receiveBytes(apdu.getOffsetCdata());
        }
        if (total != incoming) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        return total;
    }

    private void send(APDU apdu, short length) {
        apdu.setOutgoing();
        apdu.setOutgoingLength(length);
        apdu.sendBytesLong(work, (short) 0, length);
    }
}
