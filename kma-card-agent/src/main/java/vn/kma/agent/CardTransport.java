package vn.kma.agent;

/**
 * Interface tầng Transport dùng chung cho cả Simulator (jcsl / mock) và đầu đọc
 * NFC PC/SC thật. Tách biệt tầng này giúp CardClient, Local Bridge, Frontend và
 * Backend giữ nguyên 100% khi đổi phần cứng.
 */
public interface CardTransport {

    /**
     * Giá trị báo cáo lên API backend: "PCSC" hoặc "SIMULATOR".
     */
    String transportType();

    /**
     * Kiểm tra nhanh xem có đầu đọc/thẻ (hoặc simulator) sẵn sàng hay không.
     */
    boolean isCardPresent();

    /**
     * Mở phiên làm việc với thẻ trước khi gửi chuỗi APDU.
     */
    void connect() throws CardOperationException;

    /**
     * Gửi một lệnh APDU thô (CLA INS P1 P2 [Lc Data] [Le]) và nhận về response APDU
     * (Data || SW1 SW2).
     */
    byte[] transmit(byte[] commandApdu) throws CardOperationException;

    /**
     * Ngắt phiên làm việc với thẻ (đảm bảo reset trạng thái transient/PIN trên
     * thẻ).
     */
    void disconnect();
}
