package vn.kma.agent;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.locks.ReentrantLock;

/**
 * APDU Protocol Client cho giao thức KMA SmartCard RSA v1 / v1.1.
 * Đảm bảo:
 * - Luôn SELECT AID F04B4D4149445001 trước mỗi phiên thao tác.
 * - Không bao giờ tự retry lệnh VERIFY PIN hoặc VERIFY PUK.
 * - Xóa trắng mảng byte PIN/PUK ngay trong khối finally.
 * - Ký trên đúng raw bytes sau khi decode Base64 (32..100 byte), không ký chuỗi Base64.
 */
public final class CardClient {

    /** AID mặc định của KMA Identity Applet. Có thể ghi đè qua cấu hình `card.appletAid`. */
    public static final byte[] APPLET_AID = new byte[] {
            (byte) 0xF0, 0x4B, 0x4D, 0x41, 0x49, 0x44, 0x50, 0x01
    };

    private static final byte CLA_KMA = (byte) 0x80;
    private static final byte INS_GET_CARD_ID = 0x10;
    private static final byte INS_GET_MODULUS = 0x20;
    private static final byte INS_GET_EXPONENT = 0x21;
    private static final byte INS_SIGN = 0x30;
    private static final byte INS_VERIFY_PIN = 0x40;
    private static final byte INS_CHANGE_PIN = 0x42;
    // Mở rộng v1.1 cho Reset & Nạp lại thông tin user
    private static final byte INS_VERIFY_ADMIN_PUK = 0x44;
    private static final byte INS_RESET_CARD = 0x50;
    private static final byte INS_WRITE_PROFILE = 0x52;
    private static final byte INS_READ_PROFILE = 0x54;

    private static final int MAX_PROFILE_BYTES = 240;

    private final CardTransport transport;
    private final byte[] appletAid;
    private final ReentrantLock lock = new ReentrantLock();

    public record CardIdentity(
            String cardIdentifier,
            String publicKeySpki,
            String fingerprintSha256,
            String transport
    ) {}

    public record UserProfile(
            boolean provisioned,
            String userCode,
            String fullName,
            String orgUnit,
            String issuedAt
    ) {}

    public CardClient(CardTransport transport) {
        this(transport, APPLET_AID);
    }

    public CardClient(CardTransport transport, byte[] appletAid) {
        this.transport = transport;
        this.appletAid = appletAid == null ? APPLET_AID.clone() : appletAid.clone();
    }

    public String transportType() {
        return transport.transportType();
    }

    public boolean isCardPresent() {
        if (!lock.tryLock()) {
            return true;
        }
        try {
            return transport.isCardPresent();
        } finally {
            lock.unlock();
        }
    }

    public CardIdentity readIdentity() throws CardOperationException {
        lock.lock();
        try {
            transport.connect();
            selectApplet();
            return readIdentityConnected();
        } finally {
            try {
                transport.disconnect();
            } finally {
                lock.unlock();
            }
        }
    }

    public String signChallenge(String payloadBase64, char[] pinChars) throws CardOperationException {
        byte[] payload = null;
        byte[] pinBytes = null;

        lock.lock();
        try {
            payload = decodeAndValidatePayload(payloadBase64);
            pinBytes = validateAndEncodePin(pinChars, "PIN");
            transport.connect();
            selectApplet();

            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_VERIFY_PIN, pinBytes, null), "VERIFY_PIN");

            byte[] signatureBytes = sendAndExpectOk(
                    buildApduWithData(CLA_KMA, INS_SIGN, payload, (byte) 0x00), "SIGN_CHALLENGE");
            if (signatureBytes.length != 256) {
                throw new CardOperationException(
                        "INVALID_SIGNATURE_LENGTH", 502,
                        "Chữ ký RSA-2048 phải đúng 256 byte, nhận được: " + signatureBytes.length);
            }
            return Base64.getEncoder().encodeToString(signatureBytes);
        } finally {
            if (pinBytes != null) Arrays.fill(pinBytes, (byte) 0);
            if (payload != null) Arrays.fill(payload, (byte) 0);
            if (pinChars != null) {
                Arrays.fill(pinChars, '\0');
            }
            try {
                transport.disconnect();
            } finally {
                lock.unlock();
            }
        }
    }

    public void changePin(char[] currentPinChars, char[] newPinChars) throws CardOperationException {
        byte[] currentPin = null;
        byte[] newPin = null;

        lock.lock();
        try {
            currentPin = validateAndEncodePin(currentPinChars, "PIN hiện tại");
            newPin = validateAndEncodePin(newPinChars, "PIN mới");
            transport.connect();
            selectApplet();

            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_VERIFY_PIN, currentPin, null), "VERIFY_PIN");
            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_CHANGE_PIN, newPin, null), "CHANGE_PIN");
        } finally {
            if (currentPin != null) Arrays.fill(currentPin, (byte) 0);
            if (newPin != null) Arrays.fill(newPin, (byte) 0);
            if (currentPinChars != null) Arrays.fill(currentPinChars, '\0');
            if (newPinChars != null) Arrays.fill(newPinChars, '\0');
            try {
                transport.disconnect();
            } finally {
                lock.unlock();
            }
        }
    }

    /**
     * Reset thẻ, xóa profile cũ, sinh Card ID + cặp khóa RSA-2048 mới và đặt PIN khởi tạo.
     * Yêu cầu Admin PUK hợp lệ (INS 44) trước khi gọi INS 50.
     */
    public CardIdentity resetCard(char[] adminPukChars, char[] initialPinChars) throws CardOperationException {
        byte[] pukBytes = null;
        byte[] initialPin = null;

        lock.lock();
        try {
            pukBytes = validateAndEncodePuk(adminPukChars);
            initialPin = validateAndEncodePin(initialPinChars, "PIN khởi tạo");
            transport.connect();
            selectApplet();

            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_VERIFY_ADMIN_PUK, pukBytes, null), "VERIFY_ADMIN_PUK");
            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_RESET_CARD, initialPin, null), "RESET_CARD");

            // Đọc ngay Card ID + Public Key mới sau khi Re-key để trả về Web UI/Backend
            return readIdentityConnected();
        } finally {
            if (pukBytes != null) Arrays.fill(pukBytes, (byte) 0);
            if (initialPin != null) Arrays.fill(initialPin, (byte) 0);
            if (adminPukChars != null) Arrays.fill(adminPukChars, '\0');
            if (initialPinChars != null) Arrays.fill(initialPinChars, '\0');
            try {
                transport.disconnect();
            } finally {
                lock.unlock();
            }
        }
    }

    /**
     * Nạp metadata định danh cơ bản của user xuống thẻ (định dạng UTF-8: userCode|fullName|orgUnit|issuedAt).
     * Yêu cầu Admin PUK hợp lệ (INS 44) trước khi gọi INS 52, sau đó đọc ngược lại (INS 54) để xác nhận.
     */
    public UserProfile provisionProfile(char[] adminPukChars,
                                        String userCode,
                                        String fullName,
                                        String orgUnit,
                                        String issuedAt) throws CardOperationException {
        byte[] pukBytes = null;
        byte[] profileBytes = null;

        lock.lock();
        try {
            pukBytes = validateAndEncodePuk(adminPukChars);
            profileBytes = encodeProfilePayload(userCode, fullName, orgUnit, issuedAt);
            transport.connect();
            selectApplet();

            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_VERIFY_ADMIN_PUK, pukBytes, null), "VERIFY_ADMIN_PUK");
            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_WRITE_PROFILE, profileBytes, null), "WRITE_PROFILE");

            return readProfileConnected();
        } finally {
            if (profileBytes != null) Arrays.fill(profileBytes, (byte) 0);
            if (pukBytes != null) Arrays.fill(pukBytes, (byte) 0);
            if (adminPukChars != null) Arrays.fill(adminPukChars, '\0');
            try {
                transport.disconnect();
            } finally {
                lock.unlock();
            }
        }
    }

    /**
     * Đọc metadata cơ bản của user đang lưu trên thẻ (chỉ dùng để hiển thị/đối chiếu, không dùng để phân quyền).
     */
    public UserProfile readProfile() throws CardOperationException {
        lock.lock();
        try {
            transport.connect();
            selectApplet();
            return readProfileConnected();
        } finally {
            try {
                transport.disconnect();
            } finally {
                lock.unlock();
            }
        }
    }

    private CardIdentity readIdentityConnected() throws CardOperationException {
        byte[] cardIdBytes = sendAndExpectOk(
                new byte[] { CLA_KMA, INS_GET_CARD_ID, 0x00, 0x00, 0x10 }, "GET_CARD_ID");
        if (cardIdBytes.length != 16) {
            throw new CardOperationException(
                    "INVALID_CARD_ID", 502,
                    "Card ID trả về phải đúng 16 byte, nhận được: " + cardIdBytes.length);
        }

        byte[] modulus = sendAndExpectOk(
                new byte[] { CLA_KMA, INS_GET_MODULUS, 0x00, 0x00, 0x00 }, "GET_MODULUS");
        if (modulus.length != 256) {
            throw new CardOperationException(
                    "INVALID_MODULUS_LENGTH", 502,
                    "Contract v1 yêu cầu RSA-2048 modulus đúng 256 byte, nhận được: " + modulus.length);
        }

        byte[] exponent = sendAndExpectOk(
                new byte[] { CLA_KMA, INS_GET_EXPONENT, 0x00, 0x00, 0x08 }, "GET_EXPONENT");
        if (exponent.length == 0) {
            throw new CardOperationException("INVALID_EXPONENT", 502, "RSA exponent rỗng.");
        }

        byte[] spkiDer = encodeRsaSpkiDer(modulus, exponent);
        String spkiBase64 = Base64.getEncoder().encodeToString(spkiDer);
        String fingerprint = sha256Hex(spkiDer);

        return new CardIdentity(
                toUpperHex(cardIdBytes),
                spkiBase64,
                fingerprint,
                transport.transportType()
        );
    }

    private UserProfile readProfileConnected() throws CardOperationException {
        byte[] raw = sendAndExpectOk(
                new byte[] { CLA_KMA, INS_READ_PROFILE, 0x00, 0x00, 0x00 }, "READ_PROFILE");
        if (raw.length == 0) {
            return new UserProfile(false, "", "", "", "");
        }
        String text = new String(raw, StandardCharsets.UTF_8);
        String[] parts = text.split("\\|", -1);
        String userCode = parts.length > 0 ? parts[0] : "";
        String fullName = parts.length > 1 ? parts[1] : "";
        String orgUnit = parts.length > 2 ? parts[2] : "";
        String issuedAt = parts.length > 3 ? parts[3] : "";
        return new UserProfile(true, userCode, fullName, orgUnit, issuedAt);
    }

    private void selectApplet() throws CardOperationException {
        byte[] selectApdu = new byte[5 + appletAid.length];
        selectApdu[0] = 0x00;
        selectApdu[1] = (byte) 0xA4;
        selectApdu[2] = 0x04;
        selectApdu[3] = 0x00;
        selectApdu[4] = (byte) appletAid.length;
        System.arraycopy(appletAid, 0, selectApdu, 5, appletAid.length);
        sendAndExpectOk(selectApdu, "SELECT_APPLET");
    }

    private byte[] sendAndExpectOk(byte[] commandApdu, String operation) throws CardOperationException {
        byte[] rawResponse;
        try {
            rawResponse = transport.transmit(commandApdu);
        } finally {
            Arrays.fill(commandApdu, (byte) 0);
        }
        if (rawResponse == null || rawResponse.length < 2) {
            throw new CardOperationException("INVALID_APDU_RESPONSE", 502, "Phản hồi APDU không hợp lệ.");
        }
        int sw1 = rawResponse[rawResponse.length - 2] & 0xFF;
        int sw2 = rawResponse[rawResponse.length - 1] & 0xFF;
        int sw = (sw1 << 8) | sw2;
        if (sw != 0x9000) {
            throw CardOperationException.fromStatusWord(sw, operation);
        }
        return Arrays.copyOf(rawResponse, rawResponse.length - 2);
    }

    private static byte[] buildApduWithData(byte cla, byte ins, byte[] data, Byte le) {
        int totalLen = 5 + data.length + (le == null ? 0 : 1);
        byte[] apdu = new byte[totalLen];
        apdu[0] = cla;
        apdu[1] = ins;
        apdu[2] = 0x00;
        apdu[3] = 0x00;
        apdu[4] = (byte) data.length;
        System.arraycopy(data, 0, apdu, 5, data.length);
        if (le != null) {
            apdu[5 + data.length] = le;
        }
        return apdu;
    }

    private static byte[] decodeAndValidatePayload(String payloadBase64) throws CardOperationException {
        if (payloadBase64 == null || payloadBase64.isBlank()) {
            throw new CardOperationException("INVALID_PAYLOAD", 400, "Thiếu payload challenge cần ký.");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(payloadBase64.trim());
        } catch (IllegalArgumentException e) {
            throw new CardOperationException("INVALID_PAYLOAD_BASE64", 400, "Payload không đúng định dạng Base64.");
        }
        if (decoded.length < 32 || decoded.length > 100) {
            throw new CardOperationException(
                    "INVALID_PAYLOAD_LENGTH", 400,
                    "Payload sau khi decode Base64 phải dài từ 32 đến 100 byte (nhận được " + decoded.length + " byte).");
        }
        return decoded;
    }

    private static byte[] validateAndEncodePin(char[] pinChars, String label) throws CardOperationException {
        if (pinChars == null || pinChars.length < 6 || pinChars.length > 12) {
            throw new CardOperationException("INVALID_PIN_FORMAT", 400, label + " phải gồm 6 đến 12 chữ số.");
        }
        byte[] bytes = new byte[pinChars.length];
        for (int i = 0; i < pinChars.length; i++) {
            char c = pinChars[i];
            if (c < '0' || c > '9') {
                Arrays.fill(bytes, (byte) 0);
                throw new CardOperationException("INVALID_PIN_FORMAT", 400, label + " chỉ được phép chứa chữ số 0-9.");
            }
            bytes[i] = (byte) c;
        }
        return bytes;
    }

    private static byte[] validateAndEncodePuk(char[] pukChars) throws CardOperationException {
        if (pukChars == null || pukChars.length < 8 || pukChars.length > 16) {
            throw new CardOperationException("INVALID_PUK_FORMAT", 400, "Admin PUK phải gồm 8 đến 16 ký tự ASCII.");
        }
        byte[] bytes = new byte[pukChars.length];
        for (int i = 0; i < pukChars.length; i++) {
            char c = pukChars[i];
            if (c < 0x21 || c > 0x7E) {
                Arrays.fill(bytes, (byte) 0);
                throw new CardOperationException("INVALID_PUK_FORMAT", 400, "Admin PUK chứa ký tự không hợp lệ.");
            }
            bytes[i] = (byte) c;
        }
        return bytes;
    }

    private static byte[] encodeProfilePayload(String userCode, String fullName, String orgUnit, String issuedAt)
            throws CardOperationException {
        if (userCode == null || userCode.isBlank()) {
            throw new CardOperationException("INVALID_PROFILE", 400, "Thiếu trường bắt buộc userCode.");
        }
        if (fullName == null || fullName.isBlank()) {
            throw new CardOperationException("INVALID_PROFILE", 400, "Thiếu trường bắt buộc fullName.");
        }
        String sanitized = sanitizeField(userCode) + "|"
                + sanitizeField(fullName) + "|"
                + sanitizeField(orgUnit == null ? "" : orgUnit) + "|"
                + sanitizeField(issuedAt == null ? "" : issuedAt);

        byte[] encoded = sanitized.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_PROFILE_BYTES) {
            throw new CardOperationException(
                    "PROFILE_TOO_LARGE", 400,
                    "Dữ liệu profile vượt quá giới hạn " + MAX_PROFILE_BYTES + " byte UTF-8 (hiện tại: " + encoded.length + " byte).");
        }
        return encoded;
    }

    private static String sanitizeField(String value) {
        return value.trim().replace("|", " ").replace("\r", "").replace("\n", "");
    }

    private static byte[] encodeRsaSpkiDer(byte[] modulus, byte[] exponent) throws CardOperationException {
        try {
            RSAPublicKeySpec spec = new RSAPublicKeySpec(new BigInteger(1, modulus), new BigInteger(1, exponent));
            PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(spec);
            return pub.getEncoded();
        } catch (Exception e) {
            throw new CardOperationException("SPKI_ENCODE_ERROR", 500, "Không thể tạo khóa công khai SPKI DER.", e);
        }
    }

    private static String sha256Hex(byte[] data) throws CardOperationException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toUpperHex(md.digest(data));
        } catch (Exception e) {
            throw new CardOperationException("HASH_ERROR", 500, "Không thể tính fingerprint SHA-256.", e);
        }
    }

    private static String toUpperHex(byte[] bytes) {
        char[] hexArray = "0123456789ABCDEF".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hexArray[v >>> 4];
            out[i * 2 + 1] = hexArray[v & 0x0F];
        }
        return new String(out);
    }
}
