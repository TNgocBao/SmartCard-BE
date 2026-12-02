package vn.kma.desktop.agent;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import vn.kma.desktop.card.*;

/**
 * Loopback-only card agent for the workstation. PIN and Admin PUK never leave this process and are never logged.
 * Reset / re-key / profile provisioning depend on applet v1.1 (PUK-backed admin commands); the current lab applet
 * (v1) does not implement them, so those routes return an explicit unsupported error instead of a hardcoded fallback.
 */
public final class LocalCardAgent {
    public static final String CLIENT_HEADER = "X-KMA-Bridge-Client";
    public static final String CLIENT_HEADER_VALUE = "kma-idp-web-v1";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Object CARD_LOCK = new Object();
    private static final Set<String> ALLOWED_ORIGINS = Set.of("http://127.0.0.1:18787", "http://localhost:18787");

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("CARD_AGENT_PORT", "18787"));
        String defaultTransport = System.getenv().getOrDefault("CARD_AGENT_TRANSPORT", "PCSC");
        boolean allowSimulator = Boolean.parseBoolean(System.getenv().getOrDefault("CARD_AGENT_ALLOW_SIMULATOR", "false"));
        if (!Set.of("PCSC", "SIMULATOR").contains(defaultTransport)) throw new IllegalArgumentException("CARD_AGENT_TRANSPORT must be PCSC or SIMULATOR");
        if ("SIMULATOR".equals(defaultTransport) && !allowSimulator) throw new IllegalArgumentException("SIMULATOR transport requires CARD_AGENT_ALLOW_SIMULATOR=true");
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 16);
        server.createContext("/", exchange -> handle(exchange, defaultTransport, allowSimulator));
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(1)));
        server.start();
        System.out.println("KMA Card Agent: http://127.0.0.1:" + port + " defaultTransport=" + defaultTransport);
    }

    private static void handle(HttpExchange x, String defaultTransport, boolean allowSimulator) {
        try {
            String path = x.getRequestURI().getPath();
            if (!Set.of("GET", "POST").contains(x.getRequestMethod())) { reply(x, 405, Map.of("code", "METHOD_NOT_ALLOWED")); return; }
            String origin = x.getRequestHeaders().getFirst("Origin");
            if (origin != null && !ALLOWED_ORIGINS.contains(origin)) { reply(x, 403, Map.of("code", "ACCESS_DENIED")); return; }

            if ("/health".equals(path) && "GET".equals(x.getRequestMethod())) {
                reply(x, 200, Map.of("status", "UP", "cardPresent", cardPresent(defaultTransport, allowSimulator), "transport", defaultTransport));
                return;
            }
            if (path.startsWith("/card/")) {
                if (!CLIENT_HEADER_VALUE.equals(x.getRequestHeaders().getFirst(CLIENT_HEADER))) { reply(x, 403, Map.of("code", "AGENT_CLIENT_HEADER_REQUIRED")); return; }
                route(x, path, defaultTransport, allowSimulator);
                return;
            }
            reply(x, 404, Map.of("code", "RESOURCE_NOT_FOUND"));
        } catch (CardOperationException e) {
            reply(x, 400, Map.of("code", e.code(), "remainingTries", e.remainingTries()));
        } catch (Exception e) {
            reply(x, 500, Map.of("code", "INTERNAL_ERROR"));
        } finally {
            x.close();
        }
    }

    private static void route(HttpExchange x, String path, String defaultTransport, boolean allowSimulator) throws Exception {
        JsonNode data = "POST".equals(x.getRequestMethod()) ? body(x) : JSON.createObjectNode();
        String transport = resolveTransport(x, data, defaultTransport, allowSimulator);
        if (transport == null) return; // response already written

        switch (path) {
            case "/card/identity" -> {
                if (!"GET".equals(x.getRequestMethod())) { reply(x, 405, Map.of("code", "METHOD_NOT_ALLOWED")); return; }
                withClient(transport, allowSimulator, client -> {
                    var identity = client.identity();
                    reply(x, 200, Map.of("cardIdentifier", identity.identifier(), "publicKeySpki", identity.publicKeySpki(), "fingerprintSha256", identity.fingerprint()));
                });
            }
            case "/card/sign" -> {
                if (!"POST".equals(x.getRequestMethod())) { reply(x, 405, Map.of("code", "METHOD_NOT_ALLOWED")); return; }
                String payload = data.path("payload").asText();
                char[] pin = data.path("pin").asText().toCharArray();
                try {
                    withClient(transport, allowSimulator, client -> {
                        byte[] signature = client.sign(Base64.getDecoder().decode(payload), pin);
                        reply(x, 200, Map.of("signature", Base64.getEncoder().encodeToString(signature)));
                    });
                } finally { Arrays.fill(pin, '\0'); }
            }
            case "/card/change-pin" -> {
                if (!"POST".equals(x.getRequestMethod())) { reply(x, 405, Map.of("code", "METHOD_NOT_ALLOWED")); return; }
                char[] current = data.path("currentPin").asText().toCharArray();
                char[] next = data.path("newPin").asText().toCharArray();
                try {
                    withClient(transport, allowSimulator, client -> { client.changePin(current, next); reply(x, 200, Map.of("status", "OK")); });
                } finally { Arrays.fill(current, '\0'); Arrays.fill(next, '\0'); }
            }
            case "/card/reset" -> reply(x, 501, Map.of("code", "CARD_RESET_UNSUPPORTED"));
            case "/card/provision" -> reply(x, 501, Map.of("code", "CARD_PROVISION_UNSUPPORTED"));
            case "/card/profile" -> reply(x, 501, Map.of("code", "CARD_PROFILE_UNSUPPORTED"));
            default -> reply(x, 404, Map.of("code", "RESOURCE_NOT_FOUND"));
        }
    }

    private static String resolveTransport(HttpExchange x, JsonNode data, String defaultTransport, boolean allowSimulator) throws Exception {
        String value = null;
        String query = x.getRequestURI().getRawQuery();
        if (query != null) for (String pair : query.split("&")) {
            if (pair.startsWith("transport=")) { value = URLDecoder.decode(pair.substring("transport=".length()), StandardCharsets.UTF_8); break; }
        }
        if (value == null || value.isBlank()) value = data.path("transport").asText();
        if (value == null || value.isBlank()) value = defaultTransport;
        if (!Set.of("PCSC", "SIMULATOR").contains(value)) { reply(x, 400, Map.of("code", "INVALID_TRANSPORT")); return null; }
        if ("SIMULATOR".equals(value) && !allowSimulator) { reply(x, 403, Map.of("code", "SIMULATOR_DISABLED")); return null; }
        return value;
    }

    private interface CardAction { void run(CardClient client) throws Exception; }

    private static void withClient(String transport, boolean allowSimulator, CardAction action) throws Exception {
        boolean simulator = "SIMULATOR".equals(transport);
        synchronized (CARD_LOCK) {
            try (var cardTransport = new PcscTransport(simulator, "127.0.0.1", 9025)) {
                action.run(new CardClient(cardTransport));
            }
        }
    }

    private static boolean cardPresent(String defaultTransport, boolean allowSimulator) {
        String transport = defaultTransport;
        if ("SIMULATOR".equals(transport) && !allowSimulator) return false;
        try { withClient(transport, allowSimulator, client -> { }); return true; } catch (Exception e) { return false; }
    }

    private static JsonNode body(HttpExchange x) throws Exception {
        byte[] bytes = x.getRequestBody().readNBytes(65537);
        if (bytes.length > 65536) throw new IllegalArgumentException();
        JsonNode data = JSON.readTree(bytes);
        if (data == null || !data.isObject()) throw new IllegalArgumentException();
        return data;
    }

    private static void reply(HttpExchange x, int status, Object data) {
        try {
            byte[] bytes = JSON.writeValueAsBytes(data);
            x.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            x.getResponseHeaders().set("Cache-Control", "no-store");
            x.sendResponseHeaders(status, bytes.length);
            x.getResponseBody().write(bytes);
        } catch (Exception ignore) {
        }
    }
}
