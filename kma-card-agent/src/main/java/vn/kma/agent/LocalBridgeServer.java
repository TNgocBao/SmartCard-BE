package vn.kma.agent;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;

/**
 * Local Workstation HTTP Bridge cho KMA Identity.
 * - Chỉ lắng nghe trên 127.0.0.1.
 * - Kiểm tra chặt Host, Origin (whitelist), Private Network Access (PNA) và custom header X-KMA-Bridge-Client.
 * - Hỗ trợ đầy đủ đọc định danh, ký challenge, đổi PIN, reset/re-key và nạp/đọc profile user.
 * - Không bao giờ ghi log PIN hoặc Admin PUK.
 */
public final class LocalBridgeServer {

    private static final int MAX_BODY_BYTES = 16 * 1024;

    private final AgentConfig config;
    private final CardClient cardClient;
    private HttpServer server;

    public LocalBridgeServer(AgentConfig config, CardClient cardClient) {
        this.config = config;
        this.cardClient = cardClient;
    }

    public void start() throws IOException {
        InetSocketAddress bindAddr = new InetSocketAddress(InetAddress.getByName(config.getHost()), config.getPort());
        this.server = HttpServer.create(bindAddr, 0);
        this.server.setExecutor(Executors.newFixedThreadPool(4));

        this.server.createContext("/health", exchange -> handleRequest(exchange, false, this::handleHealth));
        this.server.createContext("/card/identity", exchange -> handleRequest(exchange, true, this::handleIdentity));
        this.server.createContext("/card/sign", exchange -> handleRequest(exchange, true, this::handleSign));
        this.server.createContext("/card/change-pin", exchange -> handleRequest(exchange, true, this::handleChangePin));
        this.server.createContext("/card/reset", exchange -> handleRequest(exchange, true, this::handleReset));
        this.server.createContext("/card/provision", exchange -> handleRequest(exchange, true, this::handleProvision));
        this.server.createContext("/card/profile", exchange -> handleRequest(exchange, true, this::handleReadProfile));

        this.server.start();
    }

    public void stop() {
        if (this.server != null) {
            this.server.stop(1);
        }
    }

    @FunctionalInterface
    private interface RouteHandler {
        void handle(HttpExchange exchange) throws Exception;
    }

    private void handleRequest(HttpExchange exchange, boolean requireClientHeader, RouteHandler handler) {
        try {
            if (!validateHostHeader(exchange)) {
                sendError(exchange, new CardOperationException("INVALID_HOST", 403, "Header Host không hợp lệ."));
                return;
            }

            String origin = exchange.getRequestHeaders().getFirst("Origin");
            boolean hasOrigin = origin != null && !origin.isBlank();
            if (hasOrigin && !config.getAllowedOrigins().contains(origin)) {
                sendError(exchange, new CardOperationException(
                        "ORIGIN_FORBIDDEN", 403, "Origin không nằm trong danh sách cho phép."));
                return;
            }

            applyCorsAndSecurityHeaders(exchange, hasOrigin ? origin : null);

            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (requireClientHeader) {
                String clientHdr = exchange.getRequestHeaders().getFirst(config.getClientHeader());
                if (clientHdr == null || clientHdr.isBlank()) {
                    sendError(exchange, new CardOperationException(
                            "MISSING_CLIENT_HEADER", 403,
                            "Thiếu header bắt buộc " + config.getClientHeader()));
                    return;
                }
            }

            handler.handle(exchange);
        } catch (CardOperationException e) {
            sendError(exchange, e);
        } catch (Exception e) {
            sendError(exchange, new CardOperationException(
                    "INTERNAL_ERROR", 500, "Lỗi nội bộ tại Local Card Agent."));
        } finally {
            exchange.close();
        }
    }

    private void handleHealth(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "GET");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("service", "kma-local-card-agent");
        body.put("version", "1.1.0");
        body.put("transport", cardClient.transportType());
        body.put("transportMode", config.getTransportMode().name());
        body.put("pinMode", config.getPinMode().name());
        body.put("cardPresent", cardClient.isCardPresent());
        sendJson(exchange, 200, body);
    }

    private void handleIdentity(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "GET");
        CardClient.CardIdentity id = cardClient.readIdentity();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cardIdentifier", id.cardIdentifier());
        body.put("publicKeySpki", id.publicKeySpki());
        body.put("fingerprintSha256", id.fingerprintSha256());
        body.put("transport", id.transport());
        sendJson(exchange, 200, body);
    }

    private void handleSign(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "POST");
        Map<String, String> req = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        String payload = req.get("payload");

        char[] pinChars;
        if (config.getPinMode() == AgentConfig.PinMode.NATIVE_DIALOG) {
            pinChars = promptNativeSecret("Nhập mã PIN thẻ KMA SmartCard để ký xác thực:");
        } else {
            String pinStr = req.get("pin");
            pinChars = pinStr == null ? null : pinStr.toCharArray();
        }

        try {
            String signatureBase64 = cardClient.signChallenge(payload, pinChars);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("signature", signatureBase64);
            body.put("algorithm", "SHA256withRSA");
            sendJson(exchange, 200, body);
        } finally {
            if (pinChars != null) {
                Arrays.fill(pinChars, '\0');
            }
        }
    }

    private void handleChangePin(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "POST");
        Map<String, String> req = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        String currentPinStr = req.get("currentPin");
        String newPinStr = req.get("newPin");

        char[] currentPin = currentPinStr == null ? null : currentPinStr.toCharArray();
        char[] newPin = newPinStr == null ? null : newPinStr.toCharArray();
        try {
            cardClient.changePin(currentPin, newPin);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "PIN_CHANGED");
            sendJson(exchange, 200, body);
        } finally {
            if (currentPin != null) Arrays.fill(currentPin, '\0');
            if (newPin != null) Arrays.fill(newPin, '\0');
        }
    }

    private void handleReset(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "POST");
        Map<String, String> req = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        String pukStr = req.get("adminPuk");
        String initialPinStr = req.get("initialPin");

        char[] adminPuk = (config.getPinMode() == AgentConfig.PinMode.NATIVE_DIALOG && (pukStr == null || pukStr.isBlank()))
                ? promptNativeSecret("Nhập Admin PUK để Reset & sinh khóa mới cho thẻ:")
                : (pukStr == null ? null : pukStr.toCharArray());
        char[] initialPin = initialPinStr == null ? null : initialPinStr.toCharArray();

        try {
            CardClient.CardIdentity newIdentity = cardClient.resetCard(adminPuk, initialPin);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "CARD_RESET");
            body.put("cardIdentifier", newIdentity.cardIdentifier());
            body.put("publicKeySpki", newIdentity.publicKeySpki());
            body.put("fingerprintSha256", newIdentity.fingerprintSha256());
            body.put("transport", newIdentity.transport());
            sendJson(exchange, 200, body);
        } finally {
            if (adminPuk != null) Arrays.fill(adminPuk, '\0');
            if (initialPin != null) Arrays.fill(initialPin, '\0');
        }
    }

    private void handleProvision(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "POST");
        Map<String, String> req = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        String pukStr = req.get("adminPuk");
        String userCode = req.get("userCode");
        String fullName = req.get("fullName");
        String orgUnit = req.getOrDefault("orgUnit", "");
        String issuedAt = req.getOrDefault("issuedAt", Instant.now().toString());

        char[] adminPuk = (config.getPinMode() == AgentConfig.PinMode.NATIVE_DIALOG && (pukStr == null || pukStr.isBlank()))
                ? promptNativeSecret("Nhập Admin PUK để nạp thông tin người dùng xuống thẻ:")
                : (pukStr == null ? null : pukStr.toCharArray());

        try {
            CardClient.UserProfile profile = cardClient.provisionProfile(adminPuk, userCode, fullName, orgUnit, issuedAt);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "PROVISIONED");
            body.put("provisioned", profile.provisioned());
            body.put("userCode", profile.userCode());
            body.put("fullName", profile.fullName());
            body.put("orgUnit", profile.orgUnit());
            body.put("issuedAt", profile.issuedAt());
            sendJson(exchange, 200, body);
        } finally {
            if (adminPuk != null) Arrays.fill(adminPuk, '\0');
        }
    }

    private void handleReadProfile(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "GET");
        CardClient.UserProfile profile = cardClient.readProfile();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("provisioned", profile.provisioned());
        body.put("userCode", profile.userCode());
        body.put("fullName", profile.fullName());
        body.put("orgUnit", profile.orgUnit());
        body.put("issuedAt", profile.issuedAt());
        sendJson(exchange, 200, body);
    }

    private char[] promptNativeSecret(String prompt) throws CardOperationException {
        JPasswordField field = new JPasswordField(16);
        int option = JOptionPane.showConfirmDialog(
                null, field, prompt, JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (option != JOptionPane.OK_OPTION) {
            throw new CardOperationException("PIN_CANCELLED", 400, "Người dùng đã hủy nhập mã bảo mật.");
        }
        return field.getPassword();
    }

    private boolean validateHostHeader(HttpExchange exchange) {
        String host = exchange.getRequestHeaders().getFirst("Host");
        if (host == null) {
            return false;
        }
        String normalized = host.trim().toLowerCase();
        String expectedIp = config.getHost().toLowerCase() + ":" + config.getPort();
        String expectedLocalhost = "localhost:" + config.getPort();
        return normalized.equals(expectedIp) || normalized.equals(expectedLocalhost);
    }

    private void applyCorsAndSecurityHeaders(HttpExchange exchange, String allowedOrigin) {
        Headers h = exchange.getResponseHeaders();
        h.set("Cache-Control", "no-store");
        h.set("Pragma", "no-cache");
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Vary", "Origin");
        if (allowedOrigin != null) {
            h.set("Access-Control-Allow-Origin", allowedOrigin);
            h.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
            h.set("Access-Control-Allow-Headers", "Content-Type, " + config.getClientHeader());
            h.set("Access-Control-Allow-Private-Network", "true");
            h.set("Access-Control-Max-Age", "600");
        }
    }

    private static void requireMethod(HttpExchange exchange, String expected) throws CardOperationException {
        if (!expected.equalsIgnoreCase(exchange.getRequestMethod())) {
            throw new CardOperationException("METHOD_NOT_ALLOWED", 405, "Chỉ hỗ trợ phương thức " + expected);
        }
    }

    private static String readBodyUtf8(HttpExchange exchange) throws IOException, CardOperationException {
        try (InputStream in = exchange.getRequestBody()) {
            byte[] bytes = in.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw new CardOperationException("PAYLOAD_TOO_LARGE", 413, "Kích thước request vượt quá giới hạn.");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static void sendJson(HttpExchange exchange, int status, Map<String, Object> body) throws IOException {
        byte[] out = JsonUtil.toJsonObject(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, out.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(out);
        }
    }

    private static void sendError(HttpExchange exchange, CardOperationException e) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("errorCode", e.getErrorCode());
            body.put("message", e.getMessage());
            if (e.getStatusWordHex() != null) {
                body.put("statusWord", e.getStatusWordHex());
            }
            if (e.getRemainingTries() != null) {
                body.put("remainingTries", e.getRemainingTries());
            }
            sendJson(exchange, e.getHttpStatus(), body);
        } catch (IOException ignored) {
        }
    }
}
