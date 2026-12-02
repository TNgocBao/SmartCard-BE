package vn.kma.agent;

import java.util.List;
import javax.smartcardio.Card;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CardTerminal;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;
import javax.smartcardio.TerminalFactory;

/**
 * Tầng Transport làm việc với đầu đọc NFC/SmartCard thật thông qua chuẩn PC/SC (javax.smartcardio).
 * Yêu cầu đầu đọc hỗ trợ ISO 7816-4 / ISO 14443-4 (ISO-DEP / T=CL).
 */
public final class PcscTransport implements CardTransport {

    private final String readerFilter;
    private Card activeCard;
    private CardChannel activeChannel;

    public PcscTransport(String readerFilter) {
        this.readerFilter = readerFilter == null ? "" : readerFilter.trim().toLowerCase();
    }

    @Override
    public String transportType() {
        return "PCSC";
    }

    @Override
    public boolean isCardPresent() {
        try {
            CardTerminal terminal = findTerminalWithCard();
            return terminal != null;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void connect() throws CardOperationException {
        disconnect();
        try {
            CardTerminal terminal = findTerminalWithCard();
            if (terminal == null) {
                throw new CardOperationException(
                        "CARD_NOT_PRESENT", 404,
                        "Không phát hiện thẻ trên đầu đọc PC/SC. Vui lòng đặt thẻ NFC lên đầu đọc và thử lại.");
            }
            this.activeCard = terminal.connect("*");
            this.activeChannel = this.activeCard.getBasicChannel();
        } catch (CardOperationException e) {
            throw e;
        } catch (CardException e) {
            throw new CardOperationException(
                    "PCSC_CONNECT_FAILED", 503,
                    "Không thể kết nối tới thẻ qua PC/SC: " + e.getMessage(), e);
        }
    }

    @Override
    public byte[] transmit(byte[] commandApdu) throws CardOperationException {
        if (activeChannel == null) {
            throw new CardOperationException("CARD_NOT_CONNECTED", 503, "Chưa mở kết nối với thẻ PC/SC.");
        }
        try {
            ResponseAPDU response = activeChannel.transmit(new CommandAPDU(commandApdu));
            return response.getBytes();
        } catch (CardException e) {
            throw new CardOperationException(
                    "PCSC_TRANSMIT_FAILED", 502,
                    "Lỗi truyền nhận APDU qua đầu đọc PC/SC (có thể thẻ đã bị nhấc ra giữa chừng).", e);
        }
    }

    @Override
    public void disconnect() {
        if (activeCard != null) {
            try {
                // reset = true để đảm bảo thẻ reset trạng thái transient/PIN
                activeCard.disconnect(true);
            } catch (Exception ignored) {
            } finally {
                activeCard = null;
                activeChannel = null;
            }
        }
    }

    private CardTerminal findTerminalWithCard() throws CardException {
        TerminalFactory factory = TerminalFactory.getDefault();
        List<CardTerminal> terminals = factory.terminals().list();
        if (terminals == null || terminals.isEmpty()) {
            return null;
        }
        for (CardTerminal terminal : terminals) {
            if (!readerFilter.isEmpty() && !terminal.getName().toLowerCase().contains(readerFilter)) {
                continue;
            }
            if (terminal.isCardPresent()) {
                return terminal;
            }
        }
        return null;
    }
}
