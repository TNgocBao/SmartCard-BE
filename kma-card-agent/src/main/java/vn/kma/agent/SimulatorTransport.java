package vn.kma.agent;

import java.net.InetSocketAddress;
import java.util.List;
import javax.smartcardio.Card;
import javax.smartcardio.CardException;
import javax.smartcardio.CardTerminal;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;
import javax.smartcardio.TerminalFactory;

/**
 * Kết nối tới Oracle Java Card Simulator (jcsl.exe) thông qua SocketCardTerminalProvider
 * của Oracle (socketprovider.jar). Giao thức do Oracle quyết định, KHÔNG phải TCP thô
 * length-prefixed — do đó không cần tự đóng khung APDU.
 *
 * Yêu cầu khi chạy: socketprovider.jar phải nằm trên module path với
 * --add-modules ALL-MODULE-PATH (xem run.ps1), giống SmartCard-FE đã dùng cho PC/SC.
 */
public final class SimulatorTransport implements CardTransport {

    private final String host;
    private final int port;
    private final int timeoutMs;

    private Card card;

    public SimulatorTransport(String host, int port, int timeoutMs) {
        this.host = host;
        this.port = port;
        this.timeoutMs = timeoutMs;
    }

    @Override
    public String transportType() {
        return "SIMULATOR";
    }

    @Override
    public boolean isCardPresent() {
        try {
            List<CardTerminal> terminals = terminals();
            if (terminals.isEmpty()) {
                return false;
            }
            for (CardTerminal terminal : terminals) {
                try {
                    if (terminal.isCardPresent()) {
                        return true;
                    }
                } catch (CardException ignore) {
                    // continue checking other terminals
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void connect() throws CardOperationException {
        disconnect();
        registerSocketProvider();
        TerminalFactory factory;
        try {
            factory = TerminalFactory.getInstance(
                    "SocketCardTerminalFactoryType",
                    List.of(new InetSocketAddress(host, port)),
                    "SocketCardTerminalProvider");
        } catch (java.security.NoSuchProviderException | java.security.NoSuchAlgorithmException e) {
            throw new CardOperationException(
                    "SIMULATOR_PROVIDER_MISSING", 503,
                    "Oracle SocketCardTerminalProvider chưa được nạp. Hãy chạy run.ps1 để tự thêm socketprovider.jar "
                            + "(kiểm tra biến JC_HOME_SIMULATOR trỏ đúng thư mục Java Card Simulator).", e);
        }
        List<CardTerminal> terminals;
        try {
            terminals = factory.terminals().list();
        } catch (CardException e) {
            throw new CardOperationException(
                    "SIMULATOR_UNREACHABLE", 503,
                    "Không lấy được danh sách terminal simulator tại " + host + ":" + port
                            + ". Kiểm tra jcsl.exe đang chạy và đúng cổng. Lỗi: " + e.getMessage(), e);
        }
        if (terminals.isEmpty()) {
            throw new CardOperationException(
                    "SIMULATOR_UNREACHABLE", 503,
                    "Không tìm thấy terminal simulator tại " + host + ":" + port
                            + ". Kiểm tra jcsl.exe đang chạy và socketprovider.jar trên module path.");
        }
        CardTerminal terminal = terminals.stream()
                .filter(t -> {
                    try {
                        return t.isCardPresent();
                    } catch (CardException e) {
                        return false;
                    }
                })
                .findFirst()
                .orElse(terminals.get(0));
        try {
            if (!terminal.waitForCardPresent(timeoutMs)) {
                throw new CardOperationException(
                        "CARD_NOT_AVAILABLE", 503,
                        "Simulator không có thẻ (applet) sẵn sàng. Hãy cài applet KMA lên simulator rồi thử lại.");
            }
            card = terminal.connect("*");
            try {
                card.beginExclusive();
            } catch (CardException e) {
                try {
                    card.disconnect(false);
                } catch (CardException close) {
                    e.addSuppressed(close);
                }
                throw e;
            }
        } catch (CardOperationException e) {
            throw e;
        } catch (CardException e) {
            throw new CardOperationException(
                    "SIMULATOR_IO_ERROR", 502,
                    "Lỗi kết nối thẻ trên simulator: " + e.getMessage(), e);
        }
    }

    @Override
    public byte[] transmit(byte[] commandApdu) throws CardOperationException {
        if (card == null) {
            throw new CardOperationException("SIMULATOR_NOT_CONNECTED", 503, "Chưa mở kết nối tới Simulator.");
        }
        try {
            ResponseAPDU response = card.getBasicChannel().transmit(new CommandAPDU(commandApdu));
            return response.getBytes();
        } catch (CardException e) {
            throw new CardOperationException("SIMULATOR_IO_ERROR", 502,
                    "Lỗi truyền APDU với Java Card Simulator: " + String.valueOf(e.getMessage()), e);
        } catch (IllegalArgumentException e) {
            throw new CardOperationException("SIMULATOR_BAD_APDU", 502,
                    "CommandAPDU không hợp lệ khi gửi tới Simulator: " + String.valueOf(e.getMessage()), e);
        }
    }

    @Override
    public void disconnect() {
        if (card != null) {
            try {
                card.endExclusive();
            } catch (CardException ignore) {
                // best effort cleanup
            }
            try {
                card.disconnect(false);
            } catch (CardException ignore) {
                // best effort cleanup
            }
            card = null;
        }
    }

    private List<CardTerminal> terminals() throws Exception {
        TerminalFactory factory = TerminalFactory.getInstance(
                "SocketCardTerminalFactoryType",
                List.of(new InetSocketAddress(host, port)),
                "SocketCardTerminalProvider");
        return factory.terminals().list();
    }

    private static void registerSocketProvider() {
        if (java.security.Security.getProvider("SocketCardTerminalProvider") == null) {
            java.util.ServiceLoader.load(java.security.Provider.class).stream()
                    .map(java.util.ServiceLoader.Provider::get)
                    .filter(provider -> provider.getName().equals("SocketCardTerminalProvider"))
                    .findFirst()
                    .ifPresent(java.security.Security::addProvider);
        }
    }
}
