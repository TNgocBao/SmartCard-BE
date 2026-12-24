package vn.kma.agent;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Software card implementing the v2 PIN/PUK vault and profile APDU contract.
 * Persistent MOCK snapshots store wrapped data keys, retry counters and the
 * card's software RSA identity. Plaintext session keys are cleared on CLOSE.
 */
public final class InMemorySimulatorTransport implements CardTransport {

    private static final byte[] APPLET_AID = new byte[] { (byte) 0xF0, 0x4B, 0x4D, 0x41, 0x49, 0x44, 0x50, 0x01 };
    private static final int MAX_PIN_TRIES = 5;
    private static final int MAX_PUK_TRIES = 5;
    private static final int MAX_PROFILE_BYTES = 240;

    private final SecureRandom random = new SecureRandom();
    private byte[] cardId;
    private RSAPublicKey publicKey;
    private RSAPrivateKey privateKey;

    private static final byte[] INITIAL_PIN = "123456".getBytes(StandardCharsets.US_ASCII);
    private int triesRemaining = MAX_PIN_TRIES;
    private boolean pinValidated = false;

    private static final byte[] INITIAL_PUK = "99999999".getBytes(StandardCharsets.US_ASCII);
    private int adminTriesRemaining = MAX_PUK_TRIES;
    private boolean adminValidated = false;

    private final MockPortraitStore portraits = new MockPortraitStore();
    private byte[] userProfile = new byte[0];
    private final PinKeyVault vault = new PinKeyVault(INITIAL_PIN, INITIAL_PUK);
    private byte[] profileIv = new byte[16];
    private boolean appletSelected = false;

    public InMemorySimulatorTransport() {
        regenerateIdentityAndKeys();
    }

    private void regenerateIdentityAndKeys() {
        try {
            byte[] newId = new byte[16];
            random.nextBytes(newId);

            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048, random);
            KeyPair kp = kpg.generateKeyPair();

            this.cardId = newId;
            this.publicKey = (RSAPublicKey) kp.getPublic();
            this.privateKey = (RSAPrivateKey) kp.getPrivate();
        } catch (Exception e) {
            throw new IllegalStateException("Không thể khởi tạo khóa RSA-2048 cho InMemorySimulatorTransport", e);
        }
    }

    @Override
    public String transportType() {
        return "SIMULATOR";
    }

    @Override
    public boolean isCardPresent() {
        return true;
    }

    @Override
    public void connect() {
        vault.close();
        this.appletSelected = false;
        this.pinValidated = false;
        this.adminValidated = false;
    }

    @Override
    public void disconnect() {
        portraits.disconnect();
        vault.close();
        this.appletSelected = false;
        this.pinValidated = false;
        this.adminValidated = false;
    }

    java.nio.file.Path backingFile;

    @Override
    public synchronized byte[] transmit(byte[] apdu) throws CardOperationException {
        byte[] result = transmitInternal(apdu);
        if (backingFile != null && apdu != null && apdu.length > 1
                && java.util.Set.of(0x40, 0x42, 0x44, 0x46, 0x48, 0x50, 0x52, 0x66).contains(apdu[1] & 255)) {
            try {
                MockPersistence.save(this);
            } catch (Exception e) {
                throw new CardOperationException("MOCK_STORAGE_FAILED", 503, "Không lưu được trạng thái thẻ MOCK.");
            }
        }
        return result;
    }

    private byte[] transmitInternal(byte[] apdu) throws CardOperationException {
        if (apdu == null || apdu.length < 4) {
            return sw(0x6700);
        }
        int cla = apdu[0] & 0xFF;
        int ins = apdu[1] & 0xFF;
        int p1 = apdu[2] & 0xFF;
        int p2 = apdu[3] & 0xFF;

        // SELECT AID (00 A4 04 00 Lc AID [Le])
        if (cla == 0x00 && ins == 0xA4) {
            if (p1 != 0x04 || p2 != 0x00) {
                return sw(0x6A86);
            }
            if (apdu.length < 5) {
                return sw(0x6700);
            }
            int lc = apdu[4] & 0xFF;
            if (apdu.length < 5 + lc) {
                return sw(0x6700);
            }
            byte[] aid = Arrays.copyOfRange(apdu, 5, 5 + lc);
            if (!Arrays.equals(aid, APPLET_AID)) {
                this.appletSelected = false;
                this.pinValidated = false;
                this.adminValidated = false;
                return sw(0x6A82);
            }
            portraits.disconnect();
            vault.close();
            this.appletSelected = true;
            this.pinValidated = false;
            this.adminValidated = false;
            return sw(0x9000);
        }

        if (!appletSelected) {
            return sw(0x6D00);
        }
        if (cla != 0x80) {
            return sw(0x6E00);
        }
        if (p1 != 0x00 || p2 != 0x00) {
            return sw(0x6A86);
        }

        if (ins == 0x58) {
            vault.close();
            portraits.disconnect();
            pinValidated = false;
            adminValidated = false;
            return sw(0x9000);
        }
        if (ins >= 0x60 && ins <= 0x68 && (ins & 1) == 0) {
            if (ins == 0x62 && !adminValidated)
                return sw(0x6982);
            if (ins != 0x60 && !vault.isUnlocked())
                return sw(0x6982);
            try {
                byte[] result = portraits.command(ins, extractData(apdu), ins == 0x60 ? null : vault.key());
                if (ins == 0x62)
                    adminValidated = false;
                return withOk(result);
            } catch (Exception e) {
                return sw(0x6A80);
            }
        }
        return switch (ins) {
        case 0x10 -> withOk(cardId);
        case 0x20 -> withOk(toUnsignedFixedLength(publicKey.getModulus(), 256));
        case 0x21 -> withOk(toUnsignedMinimal(publicKey.getPublicExponent()));
        case 0x40 -> handleVerifyPin(extractData(apdu));
        case 0x30 -> handleSign(extractData(apdu));
        case 0x42 -> handleChangePin(extractData(apdu));
        case 0x46 -> handleRecoverPin(extractData(apdu));
        case 0x48 -> handleChangePuk(extractData(apdu));
        case 0x56 -> withOk(new byte[] { 2 });
        case 0x44 -> handleVerifyAdminPuk(extractData(apdu));
        case 0x50 -> handleResetAndRekey(extractData(apdu));
        case 0x52 -> handleWriteProfile(extractData(apdu));
        case 0x54 -> handleReadProfile();
        default -> sw(0x6D00);
        };
    }

    private byte[] handleVerifyPin(byte[] input) {
        if (triesRemaining <= 0) {
            pinValidated = false;
            return sw(0x6983);
        }
        if (input == null || input.length < 6 || input.length > 12) {
            return sw(0x6700);
        }
        if (!isAsciiDigits(input)) {
            return sw(0x6A80);
        }
        if (vault.unlock(input, false)) {
            triesRemaining = MAX_PIN_TRIES;
            pinValidated = true;
            return sw(0x9000);
        }
        pinValidated = false;
        triesRemaining--;
        if (triesRemaining <= 0) {
            return sw(0x6983);
        }
        return sw(0x63C0 | (triesRemaining & 0x0F));
    }

    private byte[] handleVerifyAdminPuk(byte[] input) {
        if (adminTriesRemaining <= 0) {
            adminValidated = false;
            return sw(0x6983);
        }
        if (input == null || input.length < 8 || input.length > 16) {
            return sw(0x6700);
        }
        if (!isAsciiPrintable(input)) {
            return sw(0x6A80);
        }
        if (vault.unlock(input, true)) {
            adminTriesRemaining = MAX_PUK_TRIES;
            adminValidated = true;
            return sw(0x9000);
        }
        adminValidated = false;
        adminTriesRemaining--;
        if (adminTriesRemaining <= 0) {
            return sw(0x6983);
        }
        return sw(0x63C0 | (adminTriesRemaining & 0x0F));
    }

    private byte[] handleSign(byte[] payload) {
        if (!pinValidated) {
            return sw(0x6982);
        }
        try {
            if (payload == null || payload.length < 32 || payload.length > 100) {
                return sw(0x6700);
            }
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(privateKey);
            sig.update(payload);
            byte[] signatureBytes = sig.sign();
            return withOk(signatureBytes);
        } catch (Exception e) {
            return sw(0x6F00);
        } finally {
            pinValidated = false;
            vault.close();
        }
    }

    private byte[] handleChangePin(byte[] newPin) {
        if (!pinValidated) {
            return sw(0x6982);
        }
        try {
            if (newPin == null || newPin.length < 6 || newPin.length > 12) {
                return sw(0x6700);
            }
            if (!isAsciiDigits(newPin)) {
                return sw(0x6A80);
            }
            vault.changePin(newPin);
            this.triesRemaining = MAX_PIN_TRIES;
            return sw(0x9000);
        } finally {
            pinValidated = false;
            vault.close();
        }
    }

    private byte[] handleRecoverPin(byte[] newPin) {
        if (!adminValidated)
            return sw(0x6982);
        try {
            if (newPin == null || newPin.length < 6 || newPin.length > 12)
                return sw(0x6700);
            if (!isAsciiDigits(newPin))
                return sw(0x6A80);
            vault.changePin(newPin);
            triesRemaining = MAX_PIN_TRIES;
            pinValidated = false;
            return sw(0x9000);
        } finally {
            adminValidated = false;
            vault.close();
        }
    }

    private byte[] handleChangePuk(byte[] newPuk) {
        if (!adminValidated)
            return sw(0x6982);
        try {
            if (newPuk == null || newPuk.length < 8 || newPuk.length > 16)
                return sw(0x6700);
            if (!isAsciiPrintable(newPuk))
                return sw(0x6A80);
            vault.changePuk(newPuk);
            adminTriesRemaining = MAX_PUK_TRIES;
            return sw(0x9000);
        } finally {
            adminValidated = false;
            vault.close();
        }
    }

    private byte[] handleResetAndRekey(byte[] data) {
        if (!adminValidated)
            return sw(0x6982);
        try {
            if (data == null || data.length < 16)
                return sw(0x6700);
            int pinLength = data[0] & 255;
            if (pinLength < 6 || pinLength > 12 || pinLength + 2 >= data.length)
                return sw(0x6700);
            int pukOffset = pinLength + 2;
            int pukLength = data[pukOffset - 1] & 255;
            if (pukLength < 8 || pukLength > 16 || pukOffset + pukLength != data.length)
                return sw(0x6700);
            byte[] newPin = Arrays.copyOfRange(data, 1, 1 + pinLength);
            byte[] newPuk = Arrays.copyOfRange(data, pukOffset, data.length);
            byte[] key = new byte[16];
            try {
                if (!isAsciiDigits(newPin) || !isAsciiPrintable(newPuk))
                    return sw(0x6A80);
                random.nextBytes(key);
                vault.initialize(key, newPin, newPuk);
                Arrays.fill(userProfile, (byte) 0);
                userProfile = new byte[0];
                portraits.clear();
                regenerateIdentityAndKeys();
                triesRemaining = MAX_PIN_TRIES;
                adminTriesRemaining = MAX_PUK_TRIES;
                pinValidated = false;
                return sw(0x9000);
            } finally {
                Arrays.fill(key, (byte) 0);
                Arrays.fill(newPin, (byte) 0);
                Arrays.fill(newPuk, (byte) 0);
            }
        } finally {
            adminValidated = false;
            vault.close();
        }
    }

    private byte[] handleWriteProfile(byte[] profileData) {
        if (portraits.length() > 0)
            return sw(0x6985);
        if (!adminValidated) {
            return sw(0x6982);
        }
        try {
            if (profileData == null || profileData.length == 0 || profileData.length > MAX_PROFILE_BYTES) {
                return sw(0x6700);
            }
            byte[] iv = new byte[16];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(vault.key(), "AES"), new IvParameterSpec(iv));
            byte[] encrypted = cipher.doFinal(profileData);
            Arrays.fill(this.userProfile, (byte) 0);
            this.profileIv = iv;
            this.userProfile = encrypted;
            return sw(0x9000);
        } catch (Exception e) {
            return sw(0x6F00);
        } finally {
            adminValidated = false;
        }
    }

    private byte[] handleReadProfile() {
        if (!vault.isUnlocked())
            return sw(0x6982);
        if (portraits.length() > 0) {
            try {
                byte[] bundle = portraits.plain(vault.key());
                return withOk(Arrays.copyOfRange(bundle, 2, 2 + PortraitData.u16(bundle, 0)));
            } catch (Exception e) {
                return sw(0x6F00);
            }
        }
        if (userProfile.length == 0)
            return withOk(userProfile);
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(vault.key(), "AES"), new IvParameterSpec(profileIv));
            return withOk(cipher.doFinal(userProfile));
        } catch (Exception e) {
            return sw(0x6F00);
        }
    }

    void writeState(java.io.DataOutput out) throws Exception {
        out.writeInt(2);
        writeBytes(out, cardId);
        writeBytes(out, publicKey.getEncoded());
        writeBytes(out, privateKey.getEncoded());
        out.writeInt(triesRemaining);
        out.writeInt(adminTriesRemaining);
        writeBytes(out, userProfile);
        vault.writeState(out);
        writeBytes(out, profileIv);
        portraits.writeState(out);
    }

    void readState(java.io.DataInput in) throws Exception {
        int version = in.readInt();
        if (version != 1 && version != 2)
            throw new java.io.IOException("Unknown snapshot version");
        cardId = readBytes(in, 16);
        var factory = java.security.KeyFactory.getInstance("RSA");
        publicKey = (RSAPublicKey) factory
                .generatePublic(new java.security.spec.X509EncodedKeySpec(readBytes(in, 1024)));
        privateKey = (RSAPrivateKey) factory
                .generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(readBytes(in, 4096)));
        byte[] legacyPin = version == 1 ? readBytes(in, 12) : null;
        triesRemaining = in.readInt();
        adminTriesRemaining = in.readInt();
        userProfile = readBytes(in, 256);
        if (version == 1) {
            byte[] legacyKey = readBytes(in, 16);
            if (legacyKey.length != 16)
                throw new java.io.IOException("Invalid legacy AES key length");
            try {
                vault.initialize(legacyKey, legacyPin, INITIAL_PUK);
            } finally {
                Arrays.fill(legacyKey, (byte) 0);
                Arrays.fill(legacyPin, (byte) 0);
            }
        } else
            vault.readState(in);
        profileIv = readBytes(in, 16);
        portraits.readState(in);
        disconnect();
    }

    static void writeBytes(java.io.DataOutput out, byte[] value) throws java.io.IOException {
        out.writeInt(value.length);
        out.write(value);
    }

    static byte[] readBytes(java.io.DataInput in, int max) throws java.io.IOException {
        int size = in.readInt();
        if (size < 0 || size > max)
            throw new java.io.IOException("Snapshot bounds");
        byte[] data = new byte[size];
        in.readFully(data);
        return data;
    }

    private static byte[] extractData(byte[] apdu) {
        if (apdu.length < 5) {
            return null;
        }
        int lc = apdu[4] & 0xFF;
        if (apdu.length < 5 + lc) {
            return null;
        }
        return Arrays.copyOfRange(apdu, 5, 5 + lc);
    }

    private static boolean isAsciiDigits(byte[] data) {
        for (byte b : data) {
            if (b < '0' || b > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiPrintable(byte[] data) {
        for (byte b : data) {
            int unsigned = b & 0xFF;
            if (unsigned < 0x21 || unsigned > 0x7E) {
                return false;
            }
        }
        return true;
    }

    private static byte[] toUnsignedFixedLength(BigInteger value, int length) {
        byte[] raw = value.toByteArray();
        if (raw.length == length) {
            return raw;
        }
        byte[] out = new byte[length];
        if (raw.length > length) {
            System.arraycopy(raw, raw.length - length, out, 0, length);
        } else {
            System.arraycopy(raw, 0, out, length - raw.length, raw.length);
        }
        return out;
    }

    private static byte[] toUnsignedMinimal(BigInteger value) {
        byte[] raw = value.toByteArray();
        if (raw.length > 1 && raw[0] == 0x00) {
            return Arrays.copyOfRange(raw, 1, raw.length);
        }
        return raw;
    }

    private static byte[] withOk(byte[] data) {
        byte[] resp = new byte[data.length + 2];
        System.arraycopy(data, 0, resp, 0, data.length);
        resp[data.length] = (byte) 0x90;
        resp[data.length + 1] = 0x00;
        return resp;
    }

    private static byte[] sw(int code) {
        return new byte[] { (byte) ((code >> 8) & 0xFF), (byte) (code & 0xFF) };
    }
}
