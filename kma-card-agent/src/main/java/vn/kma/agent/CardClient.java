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
 * APDU client cho KMA SmartCard v2: khóa PIN/PUK, hồ sơ và RSA
 * challenge–response. Đảm bảo: - Luôn SELECT AID F04B4D4149445001 trước mỗi
 * phiên thao tác. - Không bao giờ tự retry lệnh VERIFY PIN hoặc VERIFY PUK. -
 * Xóa trắng mảng byte PIN/PUK ngay trong khối finally. - Ký trên đúng raw bytes
 * sau khi decode Base64 (32..100 byte), không ký chuỗi Base64.
 */
public final class CardClient {

    /**
     * AID mặc định của KMA Identity Applet. Có thể ghi đè qua cấu hình
     * `card.appletAid`.
     */
    public static final byte[] APPLET_AID = new byte[] { (byte) 0xF0, 0x4B, 0x4D, 0x41, 0x49, 0x44, 0x50, 0x01 };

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

    public record CardIdentity(String cardIdentifier, String publicKeySpki, String fingerprintSha256,
            String transport) {
    }

    public record UserProfile(boolean provisioned, String userCode, String fullName, String orgUnit, String issuedAt,
            String photoBase64) {
    }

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
                closeSession();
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

            byte[] signatureBytes = sendAndExpectOk(buildApduWithData(CLA_KMA, INS_SIGN, payload, (byte) 0x00),
                    "SIGN_CHALLENGE");
            if (signatureBytes.length != 256) {
                throw new CardOperationException("INVALID_SIGNATURE_LENGTH", 502,
                        "Chữ ký RSA-2048 phải đúng 256 byte, nhận được: " + signatureBytes.length);
            }
            return Base64.getEncoder().encodeToString(signatureBytes);
        } finally {
            if (pinBytes != null)
                Arrays.fill(pinBytes, (byte) 0);
            if (payload != null)
                Arrays.fill(payload, (byte) 0);
            if (pinChars != null) {
                Arrays.fill(pinChars, '\0');
            }
            try {
                closeSession();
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
            if (currentPin != null)
                Arrays.fill(currentPin, (byte) 0);
            if (newPin != null)
                Arrays.fill(newPin, (byte) 0);
            if (currentPinChars != null)
                Arrays.fill(currentPinChars, '\0');
            if (newPinChars != null)
                Arrays.fill(newPinChars, '\0');
            try {
                closeSession();
            } finally {
                lock.unlock();
            }
        }
    }

    /**
     * Reset thẻ, xóa profile cũ, sinh Card ID + cặp khóa RSA-2048 mới và đặt PIN
     * khởi tạo. Yêu cầu Admin PUK hợp lệ (INS 44) trước khi gọi INS 50.
     */
    public CardIdentity resetCard(char[] adminPukChars, char[] initialPinChars) throws CardOperationException {
        return resetCard(adminPukChars, initialPinChars, adminPukChars == null ? null : adminPukChars.clone());
    }

    public CardIdentity resetCard(char[] adminPukChars, char[] initialPinChars, char[] newPukChars)
            throws CardOperationException {
        return resetCard(adminPukChars, initialPinChars, newPukChars, () -> {
        });
    }

    @FunctionalInterface
    interface BeforeReset {
        void run() throws CardOperationException;
    }

    CardIdentity resetCard(char[] adminPukChars, char[] initialPinChars, char[] newPukChars, BeforeReset beforeReset)
            throws CardOperationException {
        byte[] pukBytes = null;
        byte[] initialPin = null;
        byte[] newPuk = null;
        byte[] resetPayload = null;

        lock.lock();
        try {
            pukBytes = validateAndEncodePuk(adminPukChars);
            initialPin = validateAndEncodePin(initialPinChars, "PIN khởi tạo");
            newPuk = validateAndEncodePuk(newPukChars);
            transport.connect();
            selectApplet();

            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_VERIFY_ADMIN_PUK, pukBytes, null), "VERIFY_ADMIN_PUK");
            requireSecureApplet();
            resetPayload = new byte[initialPin.length + newPuk.length + 2];
            resetPayload[0] = (byte) initialPin.length;
            System.arraycopy(initialPin, 0, resetPayload, 1, initialPin.length);
            resetPayload[initialPin.length + 1] = (byte) newPuk.length;
            System.arraycopy(newPuk, 0, resetPayload, initialPin.length + 2, newPuk.length);
            beforeReset.run();
            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_RESET_CARD, resetPayload, null), "RESET_CARD");

            // Đọc ngay Card ID + Public Key mới sau khi Re-key để trả về Web UI/Backend
            return readIdentityConnected();
        } finally {
            if (pukBytes != null)
                Arrays.fill(pukBytes, (byte) 0);
            if (initialPin != null)
                Arrays.fill(initialPin, (byte) 0);
            if (newPuk != null)
                Arrays.fill(newPuk, (byte) 0);
            if (resetPayload != null)
                Arrays.fill(resetPayload, (byte) 0);
            if (newPukChars != null)
                Arrays.fill(newPukChars, '\0');
            if (adminPukChars != null)
                Arrays.fill(adminPukChars, '\0');
            if (initialPinChars != null)
                Arrays.fill(initialPinChars, '\0');
            try {
                closeSession();
            } finally {
                lock.unlock();
            }
        }
    }

    /**
     * Nạp metadata định danh cơ bản của user xuống thẻ (định dạng UTF-8:
     * userCode|fullName|orgUnit|issuedAt). Yêu cầu Admin PUK hợp lệ (INS 44) trước
     * khi gọi INS 52, sau đó đọc ngược lại (INS 54) để xác nhận.
     */
    public UserProfile provisionProfile(char[] adminPukChars, String userCode, String fullName, String orgUnit,
            String issuedAt) throws CardOperationException {
        return provisionProfile(adminPukChars, userCode, fullName, orgUnit, issuedAt, null, null);
    }

    public UserProfile provisionProfile(char[] adminPukChars, String userCode, String fullName, String orgUnit,
            String issuedAt, String photoBase64, java.util.function.IntConsumer progress)
            throws CardOperationException {
        byte[] photo = null;
        byte[] pukBytes = null;
        byte[] profileBytes = null;

        lock.lock();
        try {
            photo = PortraitData.jpeg(photoBase64);
            pukBytes = validateAndEncodePuk(adminPukChars);
            profileBytes = encodeProfilePayload(userCode, fullName, orgUnit, issuedAt);
            transport.connect();
            selectApplet();

            requireSecureApplet();
            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_VERIFY_ADMIN_PUK, pukBytes, null), "VERIFY_ADMIN_PUK");
            byte[] info = portraitInfo();
            if (photo != null && (info == null || PortraitData.u16(info, 3) < 8192))
                throw new CardOperationException(info == null ? "APPLET_UPDATE_REQUIRED" : "CARD_MEMORY_INSUFFICIENT",
                        409, "Cần cập nhật applet hoặc kiểm tra bộ nhớ thẻ.");
            if (info != null && PortraitData.u16(info, 3) >= 8192) {
                if (photo == null && PortraitData.u16(info, 1) > 0)
                    photo = PortraitData.photo(readBundle(info));
                byte[] bundle = PortraitData.bundle(profileBytes, photo);
                writeBundle(bundle, progress);
            } else {
                sendAndExpectOk(buildApduWithData(CLA_KMA, INS_WRITE_PROFILE, profileBytes, null), "WRITE_PROFILE");
                if (progress != null)
                    progress.accept(100);
            }
            UserProfile readBack = readProfileConnected();
            String actual = readBack.userCode() + "|" + readBack.fullName() + "|" + readBack.orgUnit() + "|"
                    + readBack.issuedAt();
            if (!readBack.provisioned() || !Arrays.equals(profileBytes, actual.getBytes(StandardCharsets.UTF_8))) {
                throw new CardOperationException("CARD_DATA_VERIFY_FAILED", 502,
                        "Hồ sơ đọc lại từ thẻ không khớp dữ liệu vừa nạp.");
            }
            return readBack;
        } finally {
            if (profileBytes != null)
                Arrays.fill(profileBytes, (byte) 0);
            if (pukBytes != null)
                Arrays.fill(pukBytes, (byte) 0);
            if (adminPukChars != null)
                Arrays.fill(adminPukChars, '\0');
            try {
                closeSession();
            } finally {
                lock.unlock();
            }
        }
    }

    /**
     * Đọc metadata cơ bản của user đang lưu trên thẻ (chỉ dùng để hiển thị/đối
     * chiếu, không dùng để phân quyền).
     */
    public UserProfile readProfile(char[] pinChars) throws CardOperationException {
        byte[] pinBytes = null;
        lock.lock();
        try {
            transport.connect();
            selectApplet();
            requireSecureApplet();
            pinBytes = validateAndEncodePin(pinChars, "PIN");
            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_VERIFY_PIN, pinBytes, null), "VERIFY_PIN");
            return readProfileConnected();
        } finally {
            if (pinBytes != null)
                Arrays.fill(pinBytes, (byte) 0);
            if (pinChars != null)
                Arrays.fill(pinChars, '\0');
            try {
                closeSession();
            } finally {
                lock.unlock();
            }
        }
    }

    public void recoverPin(char[] pukChars, char[] newPinChars) throws CardOperationException {
        byte[] newPin = null;
        try {
            newPin = validateAndEncodePin(newPinChars, "PIN mới");
            adminUpdate(pukChars, (byte) 0x46, newPin, "RECOVER_PIN");
        } finally {
            if (newPin != null)
                Arrays.fill(newPin, (byte) 0);
            if (newPinChars != null)
                Arrays.fill(newPinChars, '\0');
            if (pukChars != null)
                Arrays.fill(pukChars, '\0');
        }
    }

    public void changePuk(char[] oldPukChars, char[] newPukChars) throws CardOperationException {
        byte[] newPuk = null;
        try {
            newPuk = validateAndEncodePuk(newPukChars);
            adminUpdate(oldPukChars, (byte) 0x48, newPuk, "CHANGE_PUK");
        } finally {
            if (newPuk != null)
                Arrays.fill(newPuk, (byte) 0);
            if (newPukChars != null)
                Arrays.fill(newPukChars, '\0');
            if (oldPukChars != null)
                Arrays.fill(oldPukChars, '\0');
        }
    }

    /** Validate reset inputs and PUK before the UI retires the old backend link. */
    public void validateReset(char[] pukChars, char[] pinChars, char[] newPukChars) throws CardOperationException {
        byte[] pin = null;
        byte[] newPuk = null;
        try {
            pin = validateAndEncodePin(pinChars, "PIN khởi tạo");
            newPuk = validateAndEncodePuk(newPukChars);
            adminUpdate(pukChars, (byte) 0, null, "VERIFY_ADMIN_PUK");
        } finally {
            if (pin != null)
                Arrays.fill(pin, (byte) 0);
            if (newPuk != null)
                Arrays.fill(newPuk, (byte) 0);
            if (pinChars != null)
                Arrays.fill(pinChars, '\0');
            if (newPukChars != null)
                Arrays.fill(newPukChars, '\0');
            if (pukChars != null)
                Arrays.fill(pukChars, '\0');
        }
    }

    private void adminUpdate(char[] pukChars, byte instruction, byte[] payload, String operation)
            throws CardOperationException {
        byte[] puk = null;
        lock.lock();
        try {
            puk = validateAndEncodePuk(pukChars);
            transport.connect();
            selectApplet();
            requireSecureApplet();
            sendAndExpectOk(buildApduWithData(CLA_KMA, INS_VERIFY_ADMIN_PUK, puk, null), "VERIFY_ADMIN_PUK");
            if (instruction != 0)
                sendAndExpectOk(buildApduWithData(CLA_KMA, instruction, payload, null), operation);
        } finally {
            if (puk != null)
                Arrays.fill(puk, (byte) 0);
            if (pukChars != null)
                Arrays.fill(pukChars, '\0');
            try {
                closeSession();
            } finally {
                lock.unlock();
            }
        }
    }

    public boolean supportsSecureApplet() throws CardOperationException {
        lock.lock();
        try {
            transport.connect();
            selectApplet();
            try {
                requireSecureApplet();
                return true;
            } catch (CardOperationException e) {
                if ("APPLET_UPDATE_REQUIRED".equals(e.getErrorCode()))
                    return false;
                throw e;
            }
        } finally {
            try {
                closeSession();
            } finally {
                lock.unlock();
            }
        }
    }

    private void requireSecureApplet() throws CardOperationException {
        try {
            byte[] version = sendAndExpectOk(new byte[] { CLA_KMA, 0x56, 0, 0, 1 }, "KEY_VAULT_INFO");
            if (version.length == 1 && version[0] == 2)
                return;
        } catch (CardOperationException e) {
            if (!"INS_NOT_SUPPORTED".equals(e.getErrorCode()))
                throw e;
        }
        throw new CardOperationException("APPLET_UPDATE_REQUIRED", 409,
                "Cần cập nhật applet hỗ trợ khóa AES theo PIN/PUK.");
    }

    private CardIdentity readIdentityConnected() throws CardOperationException {
        byte[] cardIdBytes = sendAndExpectOk(new byte[] { CLA_KMA, INS_GET_CARD_ID, 0x00, 0x00, 0x10 }, "GET_CARD_ID");
        if (cardIdBytes.length != 16) {
            throw new CardOperationException("INVALID_CARD_ID", 502,
                    "Card ID trả về phải đúng 16 byte, nhận được: " + cardIdBytes.length);
        }

        byte[] modulus = sendAndExpectOk(new byte[] { CLA_KMA, INS_GET_MODULUS, 0x00, 0x00, 0x00 }, "GET_MODULUS");
        if (modulus.length != 256) {
            throw new CardOperationException("INVALID_MODULUS_LENGTH", 502,
                    "Contract v1 yêu cầu RSA-2048 modulus đúng 256 byte, nhận được: " + modulus.length);
        }

        byte[] exponent = sendAndExpectOk(new byte[] { CLA_KMA, INS_GET_EXPONENT, 0x00, 0x00, 0x08 }, "GET_EXPONENT");
        if (exponent.length == 0) {
            throw new CardOperationException("INVALID_EXPONENT", 502, "RSA exponent rỗng.");
        }

        byte[] spkiDer = encodeRsaSpkiDer(modulus, exponent);
        String spkiBase64 = Base64.getEncoder().encodeToString(spkiDer);
        String fingerprint = sha256Hex(spkiDer);

        return new CardIdentity(toUpperHex(cardIdBytes), spkiBase64, fingerprint, transport.transportType());
    }

    private UserProfile readProfileConnected() throws CardOperationException {
        byte[] info = portraitInfo(), photo = null, data;
        if (info != null && PortraitData.u16(info, 1) > 0) {
            byte[] bundle = readBundle(info);
            photo = PortraitData.photo(bundle);
            data = Arrays.copyOfRange(bundle, 2, 2 + PortraitData.u16(bundle, 0));
        } else
            data = sendAndExpectOk(new byte[] { CLA_KMA, INS_READ_PROFILE, 0, 0, 0 }, "READ_PROFILE");
        if (data.length == 0)
            return new UserProfile(false, "", "", "", "", null);
        String[] parts = new String(data, StandardCharsets.UTF_8).split("\\|", -1);
        return new UserProfile(true, parts.length > 0 ? parts[0] : "", parts.length > 1 ? parts[1] : "",
                parts.length > 2 ? parts[2] : "", parts.length > 3 ? parts[3] : "",
                photo == null || photo.length == 0 ? null : Base64.getEncoder().encodeToString(photo));
    }

    private byte[] portraitInfo() throws CardOperationException {
        try {
            byte[] info = sendAndExpectOk(new byte[] { CLA_KMA, 0x60, 0, 0, 5 }, "PORTRAIT_INFO");
            if (info.length != 5 || info[0] != 1 || PortraitData.u16(info, 1) > PortraitData.MAX_BUNDLE)
                throw PortraitData.error("PHOTO_PAYLOAD_INVALID");
            return info;
        } catch (CardOperationException e) {
            if ("INS_NOT_SUPPORTED".equals(e.getErrorCode()))
                return null;
            throw e;
        }
    }

    private byte[] readBundle(byte[] info) throws CardOperationException {
        int length = PortraitData.u16(info, 1);
        byte[] bundle = new byte[length];
        for (int offset = 0; offset < length; offset += PortraitData.CHUNK) {
            int size = Math.min(PortraitData.CHUNK, length - offset);
            byte[] request = new byte[4];
            PortraitData.put(request, 0, offset);
            PortraitData.put(request, 2, size);
            byte[] chunk = sendAndExpectOk(buildApduWithData(CLA_KMA, (byte) 0x68, request, (byte) size),
                    "PORTRAIT_READ");
            if (chunk.length != size)
                throw PortraitData.error("PHOTO_TRANSFER_INTERRUPTED");
            System.arraycopy(chunk, 0, bundle, offset, size);
        }
        return bundle;
    }

    private void writeBundle(byte[] bundle, java.util.function.IntConsumer progress) throws CardOperationException {
        byte[] begin = new byte[34];
        PortraitData.put(begin, 0, bundle.length);
        try {
            System.arraycopy(MessageDigest.getInstance("SHA-256").digest(bundle), 0, begin, 2, 32);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        sendAndExpectOk(buildApduWithData(CLA_KMA, (byte) 0x62, begin, null), "PORTRAIT_BEGIN");
        if (progress != null)
            progress.accept(0);
        for (int offset = 0; offset < bundle.length; offset += PortraitData.CHUNK) {
            int size = Math.min(PortraitData.CHUNK, bundle.length - offset);
            byte[] chunk = new byte[size + 2];
            PortraitData.put(chunk, 0, offset);
            System.arraycopy(bundle, offset, chunk, 2, size);
            sendAndExpectOk(buildApduWithData(CLA_KMA, (byte) 0x64, chunk, null), "PORTRAIT_WRITE");
            if (progress != null)
                progress.accept((offset + size) * 95 / bundle.length);
        }
        sendAndExpectOk(new byte[] { CLA_KMA, 0x66, 0, 0 }, "PORTRAIT_COMMIT");
        if (!Arrays.equals(bundle, readBundle(portraitInfo())))
            throw new CardOperationException("CARD_DATA_VERIFY_FAILED", 502,
                    "Dữ liệu đọc lại từ thẻ không khớp dữ liệu vừa nạp.");
        if (progress != null)
            progress.accept(100);
    }

    private void closeSession() {
        try {
            // Explicitly clear authorization even when a physical reader keeps the card
            // powered.
            transport.transmit(new byte[] { CLA_KMA, 0x58, 0, 0 });
        } catch (CardOperationException | RuntimeException ignored) {
            // A removed card cannot receive CLOSE; disconnect must still happen.
        } finally {
            transport.disconnect();
        }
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
            throw new CardOperationException("INVALID_PAYLOAD_LENGTH", 400,
                    "Payload sau khi decode Base64 phải dài từ 32 đến 100 byte (nhận được " + decoded.length
                            + " byte).");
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
        String sanitized = sanitizeField(userCode) + "|" + sanitizeField(fullName) + "|"
                + sanitizeField(orgUnit == null ? "" : orgUnit) + "|" + sanitizeField(issuedAt == null ? "" : issuedAt);

        byte[] encoded = sanitized.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_PROFILE_BYTES) {
            throw new CardOperationException("PROFILE_TOO_LARGE", 400, "Dữ liệu profile vượt quá giới hạn "
                    + MAX_PROFILE_BYTES + " byte UTF-8 (hiện tại: " + encoded.length + " byte).");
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
