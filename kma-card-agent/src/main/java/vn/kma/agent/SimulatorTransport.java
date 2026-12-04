package vn.kma.agent;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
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
            connect();
            return true;
        } catch (CardOperationException e) {
            return false;
        } finally {
            disconnect();
        }
    }

    @Override
    public void connect() throws CardOperationException {
        disconnect();
        registerSocketProvider();
        logApdu(String.format("[oracle-apdu %s] CONNECT %s:%d",
                Instant.now(), host, port));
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
            if (commandApdu != null && commandApdu.length >= 4) {
                int ins = commandApdu[1] & 0xff;
                int p1 = commandApdu[2] & 0xff;
                int p2 = commandApdu[3] & 0xff;
                int lc = commandApdu.length > 4 ? commandApdu[4] & 0xff : 0;
                if (commandApdu.length == 5) {
                    lc = 0;
                }
                logApdu(String.format(
                        "[oracle-apdu %s] GUI INS=%02X | %s | dữ liệu gửi=%d byte",
                        Instant.now(), ins, operationName(ins), lc));
            }
            ResponseAPDU response = card.getBasicChannel().transmit(new CommandAPDU(commandApdu));
            logApdu(String.format(
                    "[oracle-apdu %s] THẺ INS=%02X | %s | dữ liệu nhận=%d byte | SW=%04X | %s",
                    Instant.now(),
                    commandApdu[1] & 0xff,
                    operationName(commandApdu[1] & 0xff),
                    response.getData().length,
                    response.getSW(),
                    swDescription(response.getSW())));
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

    private static String insName(int ins) {
        return switch (ins) {
            case 0x10 -> "GET_CARD_ID";
            case 0x20 -> "GET_RSA_MODULUS";
            case 0x21 -> "GET_RSA_EXPONENT";
            case 0x30 -> "SIGN";
            case 0x40 -> "VERIFY_PIN";
            case 0x42 -> "CHANGE_PIN";
            case 0x44 -> "VERIFY_ADMIN_PUK";
            case 0x50 -> "RESET_CARD";
            case 0x52 -> "WRITE_PROFILE";
            case 0x54 -> "READ_PROFILE";
            case 0x60 -> "PORTRAIT_INFO";
            case 0x62 -> "PORTRAIT_BEGIN";
            case 0x64 -> "PORTRAIT_WRITE";
            case 0x66 -> "PORTRAIT_COMMIT";
            case 0x68 -> "PORTRAIT_READ";
            default -> "UNKNOWN_INS";
        };
    }

    private static String operationName(int ins) {
        if (ins == 0xa4) return "CHỌN APPLET KMA";
        return switch (ins) {
            case 0x10 -> "ĐỌC ĐỊNH DANH THẺ";
            case 0x20 -> "ĐỌC RSA MODULUS";
            case 0x21 -> "ĐỌC RSA PUBLIC EXPONENT";
            case 0x30 -> "THẺ KÝ CHALLENGE BẰNG RSA";
            case 0x40 -> "XÁC THỰC PIN";
            case 0x42 -> "THAY ĐỔI PIN";
            case 0x44 -> "XÁC THỰC PUK QUẢN TRỊ";
            case 0x50 -> "RESET VÀ TẠO LẠI KHÓA";
            case 0x52 -> "GHI PROFILE";
            case 0x54 -> "ĐỌC PROFILE";
            case 0x60 -> "ĐỌC THÔNG TIN PROFILE/ẢNH";
            case 0x62 -> "BẮT ĐẦU NẠP PROFILE/ẢNH";
            case 0x64 -> "GHI TỪNG PHẦN PROFILE/ẢNH";
            case 0x66 -> "XÁC NHẬN VÀ MÃ HÓA PROFILE/ẢNH";
            case 0x68 -> "ĐỌC TỪNG PHẦN PROFILE/ẢNH";
            default -> "INS CHƯA XÁC ĐỊNH";
        };
    }

    private static String swDescription(int sw) {
        if (sw == 0x9000) return "SUCCESS";
        if ((sw & 0xfff0) == 0x63c0) return "PIN_OR_PUK_VERIFY_FAILED_REMAINING="+(sw & 0xf);
        return switch (sw) {
            case 0x6982 -> "SECURITY_STATUS_NOT_SATISFIED";
            case 0x6983 -> "PIN_OR_PUK_BLOCKED";
            case 0x6985 -> "CONDITIONS_NOT_SATISFIED";
            case 0x6a84 -> "INSUFFICIENT_PERSISTENT_MEMORY";
            case 0x6b00 -> "WRONG_P1P2";
            case 0x6d00 -> "INS_NOT_SUPPORTED";
            case 0x6e00 -> "CLA_NOT_SUPPORTED";
            default -> "CARD_ERROR";
        };
    }

    private static synchronized void logApdu(String line) {
        System.out.println(line);
        try {
            Path logDirectory = Path.of("oracle-simulator", "state");
            Files.createDirectories(logDirectory);
            Files.writeString(
                    logDirectory.resolve("oracle-apdu.log"),
                    line + System.lineSeparator(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (Exception ignored) {
            // APDU logging must never block card operations.
        }
    }
}
