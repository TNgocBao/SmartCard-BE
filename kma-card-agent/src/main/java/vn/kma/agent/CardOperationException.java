package vn.kma.agent;

/**
 * Ngoại lệ chuẩn hóa cho mọi lỗi giao tiếp thẻ, APDU Status Word và kiểm tra
 * đầu vào. Tuyệt đối không đưa PIN hoặc raw APDU chứa PIN vào thông báo lỗi.
 */
public final class CardOperationException extends Exception {

    private final String errorCode;
    private final int httpStatus;
    private final Integer statusWord;
    private final Integer remainingTries;

    public CardOperationException(String errorCode, int httpStatus, String message) {
        this(errorCode, httpStatus, message, null, null, null);
    }

    public CardOperationException(String errorCode, int httpStatus, String message, Throwable cause) {
        this(errorCode, httpStatus, message, null, null, cause);
    }

    public CardOperationException(String errorCode, int httpStatus, String message, Integer statusWord,
            Integer remainingTries, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
        this.statusWord = statusWord;
        this.remainingTries = remainingTries;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public Integer getStatusWord() {
        return statusWord;
    }

    public Integer getRemainingTries() {
        return remainingTries;
    }

    public String getStatusWordHex() {
        return statusWord == null ? null : String.format("%04X", statusWord & 0xFFFF);
    }

    public static CardOperationException fromStatusWord(int sw, String operation) {
        int masked = sw & 0xFFFF;
        boolean verifyingPuk = "VERIFY_ADMIN_PUK".equals(operation);
        if (verifyingPuk && (masked == 0x6983 || masked == 0x63C0)) {
            return new CardOperationException("PUK_BLOCKED", 423, "PUK đã bị khóa.", masked, 0, null);
        }
        if (masked == 0x63C0) {
            return new CardOperationException("PIN_BLOCKED", 423, "PIN đã bị khóa.", masked, 0, null);
        }
        if ((masked & 0xFFF0) == 0x63C0) {
            int remaining = masked & 0x000F;
            return new CardOperationException(verifyingPuk ? "PUK_INVALID" : "PIN_INVALID", 401,
                    (verifyingPuk ? "PUK" : "PIN") + " không đúng. Số lần thử còn lại: " + remaining, masked, remaining,
                    null);
        }
        if (operation.startsWith("PORTRAIT_") && masked == 0x6A80)
            return new CardOperationException("PHOTO_PAYLOAD_INVALID", 400,
                    "Dữ liệu ảnh truyền xuống thẻ không hợp lệ.", masked, null, null);
        if (operation.startsWith("PORTRAIT_") && !operation.equals("PORTRAIT_INFO") && masked == 0x6D00)
            return new CardOperationException("APPLET_UPDATE_REQUIRED", 409, "Applet chưa hỗ trợ truyền ảnh.", masked,
                    null, null);
        if (masked == 0x6982 && java.util.Set
                .of("VERIFY_ADMIN_PUK", "WRITE_PROFILE", "RESET_CARD", "RECOVER_PIN", "CHANGE_PUK", "PORTRAIT_BEGIN")
                .contains(operation))
            return new CardOperationException("PUK_REQUIRED", 401, "Cần xác thực PUK trước thao tác này.", masked, null,
                    null);
        return switch (masked) {
        case 0x6984 -> new CardOperationException("CARD_DATA_INVALID", 409,
                "Dữ liệu hoặc hộp khóa trên thẻ không hợp lệ.", masked, null, null);
        case 0x6A84 ->
            new CardOperationException("CARD_MEMORY_INSUFFICIENT", 409, "Thẻ không đủ bộ nhớ.", masked, null, null);
        case 0x6985 -> new CardOperationException("PHOTO_TRANSFER_STATE", 409,
                "Phiên truyền ảnh không hợp lệ. Hãy thử lại.", masked, null, null);
        case 0x6982 -> new CardOperationException("PIN_REQUIRED", 401,
                "Cần xác minh PIN trước khi thực hiện thao tác: " + operation, masked, null, null);
        case 0x6983 -> new CardOperationException("PIN_BLOCKED", 423,
                "Thẻ đã bị khóa PIN do nhập sai quá số lần cho phép.", masked, 0, null);
        case 0x6700 -> new CardOperationException("WRONG_LENGTH", 400,
                "Độ dài dữ liệu APDU không hợp lệ khi thực hiện: " + operation, masked, null, null);
        case 0x6A80 -> new CardOperationException("INVALID_DATA", 400,
                "Dữ liệu đầu vào không hợp lệ khi thực hiện: " + operation, masked, null, null);
        case 0x6A82 -> new CardOperationException("APPLET_NOT_FOUND", 404,
                "Không tìm thấy KMA Identity Applet trên thẻ.", masked, null, null);
        case 0x6A86 ->
            new CardOperationException("INVALID_P1_P2", 400, "Tham số P1/P2 không hợp lệ.", masked, null, null);
        case 0x6D00 -> new CardOperationException("INS_NOT_SUPPORTED", 400,
                "Lệnh INS không được applet hỗ trợ (hoặc chưa SELECT applet).", masked, null, null);
        case 0x6E00 ->
            new CardOperationException("CLA_NOT_SUPPORTED", 400, "Lớp lệnh CLA không được hỗ trợ.", masked, null, null);
        default -> new CardOperationException("APDU_ERROR", 502,
                "Thẻ trả về mã lỗi APDU " + String.format("%04X", masked) + " khi thực hiện: " + operation, masked,
                null, null);
        };
    }
}
