package vn.kma.agent;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;

/**
 * Cấu hình cho KMA Local Card Agent.
 * Bắt buộc ràng buộc địa chỉ loopback (127.0.0.1) và danh sách Origin rõ ràng (không cho phép '*').
 */
public final class AgentConfig {

    public enum TransportMode {
        MOCK,
        SIMULATOR,
        PCSC
    }

    public enum PinMode {
        REQUEST_BODY,
        NATIVE_DIALOG
    }

    private final String host;
    private final int port;
    private final String backendBaseUrl;
    private final Set<String> allowedOrigins;
    private final String clientHeader;
    private final TransportMode transportMode;
    private final String simulatorHost;
    private final int simulatorPort;
    private final int simulatorTimeoutMs;
    private final String pcscReaderFilter;
    private final PinMode pinMode;
    private final byte[] appletAid;

    private AgentConfig(Properties props) {
        this.host = getProp(props, "agent.host", "KMA_AGENT_HOST", "127.0.0.1").trim();
        validateLoopbackHost(this.host);

        this.port = Integer.parseInt(getProp(props, "agent.port", "KMA_AGENT_PORT", "18787").trim());
        if (this.port < 1024 || this.port > 65535) {
            throw new IllegalArgumentException("agent.port phải nằm trong khoảng 1024..65535");
        }
        this.backendBaseUrl = getProp(props, "agent.backendBaseUrl", "KMA_AGENT_API_BASE_URL",
                "http://127.0.0.1:18080").trim();

        String originsRaw = getProp(props, "agent.allowedOrigins", "KMA_AGENT_ALLOWED_ORIGINS",
                "https://idp.kma.edu.vn,http://localhost:3000,http://localhost:5173");
        Set<String> origins = new LinkedHashSet<>();
        for (String item : originsRaw.split(",")) {
            String trimmed = item.trim();
            if (!trimmed.isEmpty()) {
                if ("*".equals(trimmed)) {
                    throw new IllegalArgumentException("Không được phép cấu hình wildcard '*' trong agent.allowedOrigins");
                }
                origins.add(trimmed);
            }
        }
        if (origins.isEmpty()) {
            throw new IllegalArgumentException("agent.allowedOrigins không được để trống");
        }
        this.allowedOrigins = Collections.unmodifiableSet(origins);

        this.clientHeader = getProp(props, "agent.clientHeader", "KMA_AGENT_CLIENT_HEADER", "X-KMA-Bridge-Client").trim();
        this.transportMode = TransportMode.valueOf(
                getProp(props, "agent.transport", "KMA_AGENT_TRANSPORT", "MOCK").trim().toUpperCase());
        this.simulatorHost = getProp(props, "simulator.host", "KMA_SIMULATOR_HOST", "127.0.0.1").trim();
        if (this.simulatorHost.isEmpty()) {
            throw new IllegalArgumentException("simulator.host không được để trống");
        }
        this.simulatorPort = Integer.parseInt(getProp(props, "simulator.port", "KMA_SIMULATOR_PORT", "9025").trim());
        if (this.simulatorPort < 1 || this.simulatorPort > 65535) {
            throw new IllegalArgumentException("simulator.port phải nằm trong khoảng 1..65535");
        }
        this.simulatorTimeoutMs = Integer.parseInt(getProp(props, "simulator.timeoutMs", "KMA_SIMULATOR_TIMEOUT_MS", "5000").trim());
        if (this.simulatorTimeoutMs < 1) {
            throw new IllegalArgumentException("simulator.timeoutMs phải lớn hơn 0");
        }
        this.pcscReaderFilter = getProp(props, "pcsc.readerFilter", "KMA_PCSC_READER_FILTER", "").trim();
        this.pinMode = PinMode.valueOf(
                getProp(props, "agent.pinMode", "KMA_AGENT_PIN_MODE", "REQUEST_BODY").trim().toUpperCase());
        this.appletAid = parseAid(getProp(props, "card.appletAid", "KMA_APPLET_AID", "F04B4D4149445001").trim());
    }

    /** AID phải là chuỗi hex chẵn, độ dài 10..32 ký tự (AID 5..16 byte). */
    private static byte[] parseAid(String hex) {
        if (hex.length() < 10 || hex.length() > 32 || (hex.length() & 1) == 1) {
            throw new IllegalArgumentException("card.appletAid phải là chuỗi hex chẵn 10..32 ký tự (AID 5..16 byte)");
        }
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("card.appletAid chứa ký tự không phải hex");
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static AgentConfig load(Path configPath) throws IOException {
        Properties props = new Properties();
        if (configPath != null && Files.exists(configPath)) {
            try (InputStream in = Files.newInputStream(configPath)) {
                props.load(in);
            }
        }
        return new AgentConfig(props);
    }

    private static String getProp(Properties props, String key, String envKey, String defaultValue) {
        String envVal = System.getenv(envKey);
        if (envVal != null && !envVal.isBlank()) {
            return envVal;
        }
        String sysVal = System.getProperty(key);
        if (sysVal != null && !sysVal.isBlank()) {
            return sysVal;
        }
        return props.getProperty(key, defaultValue);
    }

    private static void validateLoopbackHost(String host) {
        try {
            InetAddress address = InetAddress.getByName(host);
            if (!address.isLoopbackAddress()) {
                throw new IllegalArgumentException(
                        "Vi phạm bảo mật: agent.host chỉ được phép bind địa chỉ loopback (127.0.0.1), nhận được: " + host);
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("agent.host không hợp lệ: " + host, e);
        }
    }

    public String getHost() { return host; }
    public int getPort() { return port; }
    public String getBackendBaseUrl() { return backendBaseUrl; }
    public Set<String> getAllowedOrigins() { return allowedOrigins; }
    public String getClientHeader() { return clientHeader; }
    public TransportMode getTransportMode() { return transportMode; }
    public String getSimulatorHost() { return simulatorHost; }
    public int getSimulatorPort() { return simulatorPort; }
    public int getSimulatorTimeoutMs() { return simulatorTimeoutMs; }
    public String getPcscReaderFilter() { return pcscReaderFilter; }
    public PinMode getPinMode() { return pinMode; }
    public byte[] getAppletAid() { return appletAid.clone(); }
}
