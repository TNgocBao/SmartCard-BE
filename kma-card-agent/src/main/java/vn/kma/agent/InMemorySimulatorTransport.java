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
 * Bộ giả lập Applet KMA Identity v1.1 chạy ngay trong RAM (chế độ agent.transport=MOCK).
 * Thực thi đầy đủ contract APDU v1 + mở rộng v1.1:
 * - AID: F04B4D4149445001
 * - INS 10 (Card ID 16B), INS 20 (RSA-2048 Modulus 256B), INS 21 (Exponent)
 * - INS 40 (VERIFY User PIN, ASCII '0'-'9', 5 lần thử -> 63Cx -> 6983)
 * - INS 30 (SHA256withRSA trên 32..100 byte, reset User PIN sau khi ký)
 * - INS 42 (CHANGE User PIN 6..12 chữ số, reset User PIN sau khi đổi)
 * - INS 44 (VERIFY Admin PUK, mặc định "99999999", 8..16 ký tự ASCII in được, 5 lần thử)
 * - INS 50 (RESET & RE-KEY: yêu cầu Admin PUK, xóa profile cũ, sinh Card ID + RSA-2048 mới, đặt PIN khởi tạo)
 * - INS 52 (WRITE PROFILE: yêu cầu Admin PUK, ghi tối đa 240 byte UTF-8)
 * - INS 54 (READ PROFILE: đọc metadata cơ bản đã nạp trên thẻ)
 */
public final class InMemorySimulatorTransport implements CardTransport {

    private static final byte[] APPLET_AID = new byte[] {
            (byte) 0xF0, 0x4B, 0x4D, 0x41, 0x49, 0x44, 0x50, 0x01
    };
    private static final int MAX_PIN_TRIES = 5;
    private static final int MAX_PUK_TRIES = 5;
    private static final int MAX_PROFILE_BYTES = 240;

    private final SecureRandom random = new SecureRandom();
    private byte[] cardId;
    private RSAPublicKey publicKey;
    private RSAPrivateKey privateKey;

    private byte[] pin = "123456".getBytes(StandardCharsets.US_ASCII);
    private int triesRemaining = MAX_PIN_TRIES;
    private boolean pinValidated = false;

    private final byte[] adminPuk = "99999999".getBytes(StandardCharsets.US_ASCII);
    private int adminTriesRemaining = MAX_PUK_TRIES;
    private boolean adminValidated = false;

    private final MockPortraitStore portraits = new MockPortraitStore();
    private byte[] userProfile = new byte[0];
    private final byte[] profileKey = new byte[16];
    private byte[] profileIv = new byte[16];
    private boolean appletSelected = false;

    public InMemorySimulatorTransport() {
        random.nextBytes(profileKey);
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
        this.appletSelected = false;
        this.pinValidated = false;
        this.adminValidated = false;
    }

    @Override
    public void disconnect() {
        portraits.disconnect();
        this.appletSelected = false;
        this.pinValidated = false;
        this.adminValidated = false;
    }

    java.nio.file.Path backingFile;
    @Override
    public synchronized byte[] transmit(byte[] apdu) throws CardOperationException {
        byte[] result=transmitInternal(apdu);
        if(backingFile!=null&&apdu!=null&&apdu.length>1&&java.util.Set.of(0x40,0x42,0x44,0x50,0x52,0x66).contains(apdu[1]&255)){
            try{MockPersistence.save(this);}catch(Exception e){throw new CardOperationException("MOCK_STORAGE_FAILED",503,"Không lưu được trạng thái thẻ MOCK.");}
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

        if(ins>=0x60&&ins<=0x68&&(ins&1)==0){
            if(ins==0x62&&!adminValidated)return sw(0x6982);
            try {
                byte[] result=portraits.command(ins,extractData(apdu),profileKey);
                if(ins==0x62)adminValidated=false;
                return withOk(result);
            }catch(Exception e){return sw(0x6A80);}
        }
        return switch (ins) {
            case 0x10 -> withOk(cardId);
            case 0x20 -> withOk(toUnsignedFixedLength(publicKey.getModulus(), 256));
            case 0x21 -> withOk(toUnsignedMinimal(publicKey.getPublicExponent()));
            case 0x40 -> handleVerifyPin(extractData(apdu));
            case 0x30 -> handleSign(extractData(apdu));
            case 0x42 -> handleChangePin(extractData(apdu));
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
        if (Arrays.equals(pin, input)) {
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
        if (Arrays.equals(adminPuk, input)) {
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
            Arrays.fill(this.pin, (byte) 0);
            this.pin = Arrays.copyOf(newPin, newPin.length);
            this.triesRemaining = MAX_PIN_TRIES;
            return sw(0x9000);
        } finally {
            pinValidated = false;
        }
    }

    private byte[] handleResetAndRekey(byte[] initialPin) {
        if (!adminValidated) {
            return sw(0x6982);
        }
        try {
            if (initialPin == null || initialPin.length < 6 || initialPin.length > 12) {
                return sw(0x6700);
            }
            if (!isAsciiDigits(initialPin)) {
                return sw(0x6A80);
            }
            // Xóa sạch profile cũ và tạo mới hoàn toàn Card ID + khóa RSA-2048
            Arrays.fill(this.userProfile, (byte) 0);
            this.userProfile = new byte[0];
            random.nextBytes(profileKey);
            portraits.clear();
            regenerateIdentityAndKeys();

            Arrays.fill(this.pin, (byte) 0);
            this.pin = Arrays.copyOf(initialPin, initialPin.length);
            this.triesRemaining = MAX_PIN_TRIES;
            this.pinValidated = false;
            return sw(0x9000);
        } finally {
            adminValidated = false;
        }
    }

    private byte[] handleWriteProfile(byte[] profileData) {
        if(portraits.length()>0)return sw(0x6985);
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
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(profileKey, "AES"), new IvParameterSpec(iv));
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
        if(portraits.length()>0){
            try{byte[] bundle=portraits.plain(profileKey);return withOk(Arrays.copyOfRange(bundle,2,2+PortraitData.u16(bundle,0)));}
            catch(Exception e){return sw(0x6F00);}
        }
        if (userProfile.length == 0) return withOk(userProfile);
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(profileKey, "AES"), new IvParameterSpec(profileIv));
            return withOk(cipher.doFinal(userProfile));
        } catch (Exception e) {
            return sw(0x6F00);
        }
    }

    void writeState(java.io.DataOutput out) throws Exception {
        out.writeInt(1);writeBytes(out,cardId);writeBytes(out,publicKey.getEncoded());writeBytes(out,privateKey.getEncoded());writeBytes(out,pin);out.writeInt(triesRemaining);out.writeInt(adminTriesRemaining);
        writeBytes(out,userProfile);writeBytes(out,profileKey);writeBytes(out,profileIv);portraits.writeState(out);
    }
    void readState(java.io.DataInput in) throws Exception {
        if(in.readInt()!=1)throw new java.io.IOException("Unknown snapshot");
        cardId=readBytes(in,16);var factory=java.security.KeyFactory.getInstance("RSA");
        publicKey=(RSAPublicKey)factory.generatePublic(new java.security.spec.X509EncodedKeySpec(readBytes(in,1024)));
        privateKey=(RSAPrivateKey)factory.generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(readBytes(in,4096)));
        pin=readBytes(in,12);triesRemaining=in.readInt();adminTriesRemaining=in.readInt();
        userProfile=readBytes(in,256);byte[] key=readBytes(in,16);if(key.length!=16)throw new java.io.IOException();System.arraycopy(key,0,profileKey,0,16);profileIv=readBytes(in,16);portraits.readState(in);disconnect();
    }
    static void writeBytes(java.io.DataOutput out,byte[] value) throws java.io.IOException {out.writeInt(value.length);out.write(value);}
    static byte[] readBytes(java.io.DataInput in,int max) throws java.io.IOException {int size=in.readInt();if(size<0||size>max)throw new java.io.IOException("Snapshot bounds");byte[] data=new byte[size];in.readFully(data);return data;}
    void deleteState() throws java.io.IOException {if(backingFile!=null)java.nio.file.Files.deleteIfExists(backingFile);}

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
