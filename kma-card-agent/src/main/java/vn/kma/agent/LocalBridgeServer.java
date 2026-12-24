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
 * Local Workstation HTTP Bridge cho KMA Identity. - Chỉ lắng nghe trên
 * 127.0.0.1. - Kiểm tra chặt Host, Origin (whitelist), Private Network Access
 * (PNA) và custom header X-KMA-Bridge-Client. - Hỗ trợ đầy đủ đọc định danh, ký
 * challenge, đổi PIN, reset/re-key và nạp/đọc profile user. - Không bao giờ ghi
 * log PIN hoặc Admin PUK.
 */
public final class LocalBridgeServer {

    private static final int MAX_BODY_BYTES = 16 * 1024;

    private final AgentConfig config;
    private final CardClient cardClient;
    private HttpServer server;
    private java.util.concurrent.ExecutorService executor;
    private final CardInventory inventory;
    private final AgentBackend backend;

    private static CardClient client(HttpExchange exchange) {
        return (CardClient) exchange.getAttribute("authorizedCard");
    }

    public LocalBridgeServer(AgentConfig config, CardClient cardClient) {
        this(config, cardClient, java.util.List.of(),
                () -> new CardClient(new InMemorySimulatorTransport(), config.getAppletAid()));
    }

    public LocalBridgeServer(AgentConfig config, CardClient cardClient, java.util.List<CardClient> restored,
            java.util.function.Supplier<CardClient> factory) {
        this(config, cardClient, restored, factory,
                new AgentBackend(System.getenv().getOrDefault("KMA_AGENT_API_BASE_URL", "http://127.0.0.1:18080")));
    }

    LocalBridgeServer(AgentConfig config, CardClient cardClient, java.util.List<CardClient> restored,
            java.util.function.Supplier<CardClient> factory, AgentBackend backend) {
        this(config, cardClient, restored, factory, backend, null);
    }

    LocalBridgeServer(AgentConfig config, CardClient cardClient, java.util.List<CardClient> restored,
            java.util.function.Supplier<CardClient> factory, AgentBackend backend, CardInventory suppliedInventory) {
        this.config = config;
        this.cardClient = cardClient;
        this.backend = backend;
        try {
            this.inventory = suppliedInventory != null ? suppliedInventory
                    : config.getTransportMode() == AgentConfig.TransportMode.MOCK
                            ? new VirtualCardInventory(cardClient, factory)
                            : config.getTransportMode() == AgentConfig.TransportMode.SIMULATOR
                                    ? new OracleCardInventory(config, cardClient)
                                    : null;
            if (inventory instanceof VirtualCardInventory mock)
                for (var extra : restored)
                    mock.restore(extra);
        } catch (CardOperationException e) {
            throw new IllegalStateException("Không khởi tạo được kho thẻ", e);
        }
    }

    public void start() throws IOException {
        InetSocketAddress bindAddr = new InetSocketAddress(InetAddress.getByName(config.getHost()), config.getPort());
        this.server = HttpServer.create(bindAddr, 0);
        this.executor = Executors.newFixedThreadPool(4);
        this.server.setExecutor(executor);

        this.server.createContext("/health", exchange -> handleRequest(exchange, false, this::handleHealth));
        this.server.createContext("/card/identity", exchange -> handleRequest(exchange, true, this::handleIdentity));
        this.server.createContext("/card/sign", exchange -> handleRequest(exchange, true, this::handleSign));
        this.server.createContext("/card/change-pin", exchange -> handleRequest(exchange, true, this::handleChangePin));
        this.server.createContext("/card/reset", exchange -> handleRequest(exchange, true, this::handleReset));
        this.server.createContext("/card/reset-check",
                exchange -> handleRequest(exchange, true, this::handleResetCheck));
        server.createContext("/card/recover-pin", exchange -> handleRequest(exchange, true, this::handleRecoverPin));
        server.createContext("/card/change-puk", exchange -> handleRequest(exchange, true, this::handleChangePuk));
        this.server.createContext("/card/provision", exchange -> handleRequest(exchange, true, this::handleProvision));
        this.server.createContext("/card/profile", exchange -> handleRequest(exchange, true, this::handleReadProfile));

        this.server.createContext("/cards", exchange -> handleRequest(exchange, true, this::handleCards));
        this.server.createContext("/card/login", exchange -> handleRequest(exchange, true, this::handleLogin));
        this.server.start();
    }

    public void stop() {
        if (this.server != null) {
            this.server.stop(1);
            try {
                synchronized (cardClient) {
                    if (inventory != null)
                        inventory.close();
                }
            } catch (Exception e) {
                System.err.println("Không lưu được thẻ đang nạp: " + e.getMessage());
            }
            if (executor != null)
                executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface RouteHandler {
        void handle(HttpExchange exchange) throws Exception;
    }

    private void handleRequest(HttpExchange exchange, boolean requireClientHeader, RouteHandler handler) {
        synchronized (cardClient) {
            handleLocked(exchange, requireClientHeader, handler);
        }
    }

    private void handleLocked(HttpExchange exchange, boolean requireClientHeader, RouteHandler handler) {
        try {
            if (!validateHostHeader(exchange)) {
                sendError(exchange, new CardOperationException("INVALID_HOST", 403, "Header Host không hợp lệ."));
                return;
            }

            String origin = exchange.getRequestHeaders().getFirst("Origin");
            boolean hasOrigin = origin != null && !origin.isBlank();
            if (hasOrigin && !config.getAllowedOrigins().contains(origin)) {
                sendError(exchange, new CardOperationException("ORIGIN_FORBIDDEN", 403,
                        "Origin không nằm trong danh sách cho phép."));
                return;
            }

            applyCorsAndSecurityHeaders(exchange, hasOrigin ? origin : null);

            String path = exchange.getRequestURI().getPath();
            if (!path.equals(exchange.getHttpContext().getPath()))
                throw new CardOperationException("ROUTE_NOT_FOUND", 404, "Đường dẫn Local Card Agent không hợp lệ.");
            if (!"OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                String method = java.util.Set.of("/health", "/cards", "/card/identity").contains(path) ? "GET" : "POST";
                requireMethod(exchange, method);
            }

            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (requireClientHeader) {
                String clientHdr = exchange.getRequestHeaders().getFirst(config.getClientHeader());
                if (clientHdr == null || clientHdr.isBlank()) {
                    sendError(exchange, new CardOperationException("MISSING_CLIENT_HEADER", 403,
                            "Thiếu header bắt buộc " + config.getClientHeader()));
                    return;
                }
            }

            if (requireClientHeader && !path.equals("/card/login")) {
                var view = backend.view(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.setAttribute("cardView", view);
                if (inventory != null)
                    inventory.synchronize(view);
                if (!path.equals("/cards")) {
                    boolean management = java.util.Set.of("/card/reset", "/card/reset-check", "/card/provision",
                            "/card/recover-pin", "/card/change-puk").contains(path);
                    String id = exchange.getRequestHeaders().getFirst("X-KMA-Card-Id");
                    if ((path.equals("/card/change-pin") || path.equals("/card/sign"))
                            && !"true".equals(view.get("cardManage"))) {
                        view = new LinkedHashMap<>(view);
                        view.put("inventoryRead", "false");
                    }
                    CardClient selected;
                    if (inventory != null)
                        selected = inventory.resolve(view, id, management);
                    else {
                        boolean admin = "true".equals(view.get("inventoryRead"));
                        String actual = cardClient.readIdentity().cardIdentifier();
                        if ((management && !"true".equals(view.get("cardManage")))
                                || (!admin && !("ASSIGNED".equals(view.get("state_" + actual))
                                        && view.get("accountId").equals(view.get("owner_" + actual)))))
                            throw new CardOperationException("CARD_ACCESS_DENIED", 403, "Bạn chưa được cấp thẻ này.");
                        if (id != null && !id.equals(actual))
                            throw new CardOperationException("CARD_CHANGED", 409, "Thẻ đã thay đổi.");
                        selected = cardClient;
                    }
                    exchange.setAttribute("authorizedCard", selected);
                }
            }
            handler.handle(exchange);
        } catch (CardOperationException e) {
            sendError(exchange, e);
        } catch (Exception e) {
            sendError(exchange, new CardOperationException("INTERNAL_ERROR", 500, "Lỗi nội bộ tại Local Card Agent."));
        } finally {
            exchange.close();
        }
    }

    private void handleHealth(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "GET");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("service", "kma-local-card-agent");
        body.put("version", "1.2.0");
        body.put("keyVaultProtocol", 2);
        body.put("managedOracle", config.getTransportMode() == AgentConfig.TransportMode.SIMULATOR);
        body.put("transport", cardClient.transportType());
        body.put("transportMode", config.getTransportMode().name());
        body.put("pinMode", config.getPinMode().name());
        body.put("cardPresent", cardClient.isCardPresent());
        sendJson(exchange, 200, body);
    }

    private void handleIdentity(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "GET");
        CardClient.CardIdentity id = client(exchange).readIdentity();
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
            String signatureBase64 = client(exchange).signChallenge(payload, pinChars);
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
            client(exchange).changePin(currentPin, newPin);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "PIN_CHANGED");
            sendJson(exchange, 200, body);
        } finally {
            if (currentPin != null)
                Arrays.fill(currentPin, '\0');
            if (newPin != null)
                Arrays.fill(newPin, '\0');
        }
    }

    private void handleResetCheck(HttpExchange exchange) throws IOException, CardOperationException {
        var request = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        client(exchange).validateReset(request.getOrDefault("adminPuk", "").toCharArray(),
                request.getOrDefault("initialPin", "").toCharArray(), request.getOrDefault("newPuk", "").toCharArray());
        sendJson(exchange, 200, Map.of("status", "RESET_READY"));
    }

    private void handleReset(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "POST");
        Map<String, String> req = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        String pukStr = req.get("adminPuk");
        String initialPinStr = req.get("initialPin");

        char[] adminPuk = (config.getPinMode() == AgentConfig.PinMode.NATIVE_DIALOG
                && (pukStr == null || pukStr.isBlank()))
                        ? promptNativeSecret("Nhập Admin PUK để Reset & sinh khóa mới cho thẻ:")
                        : (pukStr == null ? null : pukStr.toCharArray());
        char[] initialPin = initialPinStr == null ? null : initialPinStr.toCharArray();

        try {
            var view = cardView(exchange);
            String oldId = client(exchange).readIdentity().cardIdentifier();
            if ("ASSIGNED".equals(view.get("state_" + oldId)))
                throw new CardOperationException("CARD_STILL_ASSIGNED", 409,
                        "Hãy thu hồi liên kết trước khi khởi tạo lại thẻ.");
            char[] newPuk = req.getOrDefault("newPuk", "").toCharArray();
            CardClient.CardIdentity newIdentity = client(exchange).resetCard(adminPuk, initialPin, newPuk, () -> {
                if (inventory != null)
                    inventory.beginReset(client(exchange));
            });
            if (inventory != null)
                inventory.refreshed(client(exchange));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "CARD_RESET");
            body.put("cardIdentifier", newIdentity.cardIdentifier());
            body.put("publicKeySpki", newIdentity.publicKeySpki());
            body.put("fingerprintSha256", newIdentity.fingerprintSha256());
            body.put("transport", newIdentity.transport());
            sendJson(exchange, 200, body);
        } finally {
            if (adminPuk != null)
                Arrays.fill(adminPuk, '\0');
            if (initialPin != null)
                Arrays.fill(initialPin, '\0');
        }
    }

    private void handleProvision(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "POST");
        Map<String, String> req = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        String pukStr = req.get("adminPuk");
        String userCode = req.get("userCode");
        String fullName = req.get("fullName");
        String cardId = client(exchange).readIdentity().cardIdentifier();
        var view = cardView(exchange);
        if ("ASSIGNED".equals(view.get("state_" + cardId))
                && !java.util.Objects.equals(userCode, view.get("userCode_" + cardId))) {
            throw new CardOperationException("CARD_PROFILE_OWNER_MISMATCH", 409,
                    "Không được đổi chủ hồ sơ khi thẻ vẫn đang được gán.");
        }
        String orgUnit = req.getOrDefault("orgUnit", "");
        String issuedAt = req.getOrDefault("issuedAt", Instant.now().toString());

        char[] adminPuk = (config.getPinMode() == AgentConfig.PinMode.NATIVE_DIALOG
                && (pukStr == null || pukStr.isBlank()))
                        ? promptNativeSecret("Nhập Admin PUK để nạp thông tin người dùng xuống thẻ:")
                        : (pukStr == null ? null : pukStr.toCharArray());

        try {
            String photo = req.get("photoBase64");
            PortraitData.jpeg(photo); // Decode and validate before opening a response or writing any APDU.
            boolean stream = "application/x-ndjson".equals(exchange.getRequestHeaders().getFirst("Accept"));
            if (stream) {
                exchange.getResponseHeaders().set("Content-Type", "application/x-ndjson; charset=utf-8");
                exchange.sendResponseHeaders(200, 0);
                try {
                    var profile = client(exchange).provisionProfile(adminPuk, userCode, fullName, orgUnit, issuedAt,
                            photo, percent -> {
                                try {
                                    writeEvent(exchange, Map.of("type", "progress", "percent", percent));
                                } catch (IOException e) {
                                    throw new java.io.UncheckedIOException(e);
                                }
                            });
                    writeEvent(exchange, Map.of("type", "result", "data", profileBody(profile)));
                } catch (CardOperationException e) {
                    var event = errorBody(e);
                    event.put("type", "error");
                    event.put("status", e.getHttpStatus());
                    writeEvent(exchange, event);
                } catch (java.io.UncheckedIOException e) {
                    return;
                } catch (Exception e) {
                    writeEvent(exchange, Map.of("type", "error", "errorCode", "PHOTO_TRANSFER_INTERRUPTED"));
                }
                return;
            }
            CardClient.UserProfile profile = client(exchange).provisionProfile(adminPuk, userCode, fullName, orgUnit,
                    issuedAt, photo, null);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "PROVISIONED");
            body.put("provisioned", profile.provisioned());
            body.put("userCode", profile.userCode());
            body.put("fullName", profile.fullName());
            body.put("orgUnit", profile.orgUnit());
            body.put("issuedAt", profile.issuedAt());
            body.put("photoBase64", profile.photoBase64());
            sendJson(exchange, 200, body);
        } finally {
            if (adminPuk != null)
                Arrays.fill(adminPuk, '\0');
        }
    }

    private void handleReadProfile(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "POST");
        CardClient.UserProfile profile = client(exchange)
                .readProfile(readSecret(exchange, "pin", "Nhập PIN để đọc hồ sơ"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("provisioned", profile.provisioned());
        body.put("userCode", profile.userCode());
        body.put("fullName", profile.fullName());
        body.put("orgUnit", profile.orgUnit());
        body.put("issuedAt", profile.issuedAt());
        body.put("photoBase64", profile.photoBase64());
        sendJson(exchange, 200, body);
    }

    private static Map<String, Object> profileBody(CardClient.UserProfile p) {
        var body = new LinkedHashMap<String, Object>();
        body.put("provisioned", p.provisioned());
        body.put("userCode", p.userCode());
        body.put("fullName", p.fullName());
        body.put("orgUnit", p.orgUnit());
        body.put("issuedAt", p.issuedAt());
        body.put("photoBase64", p.photoBase64());
        return body;
    }

    private static void writeEvent(HttpExchange exchange, Map<String, Object> event) throws IOException {
        var output = exchange.getResponseBody();
        output.write((JsonUtil.toJsonObject(event) + "\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
    }

    @SuppressWarnings("unchecked")
    private void handleCards(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "GET");
        var view = (Map<String, String>) exchange.getAttribute("cardView");
        if (inventory != null) {
            sendJson(exchange, 200, Map.of("data", inventory.list(view)));
            return;
        }
        String id = cardClient.readIdentity().cardIdentifier();
        boolean admin = "true".equals(view.get("inventoryRead"));
        boolean owner = "ASSIGNED".equals(view.get("state_" + id))
                && view.get("accountId").equals(view.get("owner_" + id));
        var rows = admin || owner
                ? java.util.List.of(Map.of("slotId", id, "cardIdentifier", id, "status",
                        view.getOrDefault("state_" + id, "FREE"), "accountId", view.getOrDefault("owner_" + id, "")))
                : java.util.List.of();
        sendJson(exchange, 200, Map.of("data", rows));
    }

    private void handleLogin(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        var body = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        String username = body.get("username");
        if (username == null || username.isBlank())
            throw new CardOperationException("INVALID_DATA", 400, "Nhập tên đăng nhập.");
        var challenge = backend.start(username);
        String id = challenge.get("cardSelector");
        CardClient selected = inventory == null ? cardClient : inventory.loginCard(id);
        if (!id.equals(VirtualCardInventory.selector(selected.readIdentity().cardIdentifier())))
            throw new CardOperationException("CARD_NOT_AVAILABLE", 404, "Thẻ đã cấp chưa được kết nối.");
        char[] pin = config.getPinMode() == AgentConfig.PinMode.NATIVE_DIALOG
                ? promptNativeSecret("Nhập PIN để đăng nhập bằng thẻ:")
                : body.getOrDefault("pin", "").toCharArray();
        try {
            String signature = selected.signChallenge(challenge.get("payload"), pin);
            sendJson(exchange, 200, Map.of("signature", signature, "challengeId", challenge.get("challengeId")));
        } finally {
            Arrays.fill(pin, '\0');
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> cardView(HttpExchange exchange) {
        return (Map<String, String>) exchange.getAttribute("cardView");
    }

    private char[] readSecret(HttpExchange exchange, String field, String prompt)
            throws IOException, CardOperationException {
        if (config.getPinMode() == AgentConfig.PinMode.NATIVE_DIALOG)
            return promptNativeSecret(prompt);
        return JsonUtil.parseFlatObject(readBodyUtf8(exchange)).getOrDefault(field, "").toCharArray();
    }

    private void handleRecoverPin(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "POST");
        var request = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        client(exchange).recoverPin(request.getOrDefault("adminPuk", "").toCharArray(),
                request.getOrDefault("newPin", "").toCharArray());
        sendJson(exchange, 200, Map.of("status", "PIN_RECOVERED"));
    }

    private void handleChangePuk(HttpExchange exchange) throws IOException, CardOperationException {
        requireMethod(exchange, "POST");
        var request = JsonUtil.parseFlatObject(readBodyUtf8(exchange));
        client(exchange).changePuk(request.getOrDefault("adminPuk", "").toCharArray(),
                request.getOrDefault("newPuk", "").toCharArray());
        sendJson(exchange, 200, Map.of("status", "PUK_CHANGED"));
    }

    private char[] promptNativeSecret(String prompt) throws CardOperationException {
        JPasswordField field = new JPasswordField(16);
        int option = JOptionPane.showConfirmDialog(null, field, prompt, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE);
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
            h.set("Access-Control-Allow-Headers",
                    "Content-Type, Authorization, X-KMA-Card-Id, " + config.getClientHeader());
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

    private static Map<String, Object> errorBody(CardOperationException error) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", error.getErrorCode());
        body.put("message", error.getMessage());
        if (error.getStatusWordHex() != null)
            body.put("statusWord", error.getStatusWordHex());
        if (error.getRemainingTries() != null)
            body.put("remainingTries", error.getRemainingTries());
        return body;
    }

    private static void sendError(HttpExchange exchange, CardOperationException e) {
        try {
            Map<String, Object> body = errorBody(e);
            sendJson(exchange, e.getHttpStatus(), body);
        } catch (IOException ignored) {
        }
    }
}
