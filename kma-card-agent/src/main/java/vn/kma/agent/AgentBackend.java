package vn.kma.agent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

/** Authorization uses only the configured IdP; redirects are disabled. */
public final class AgentBackend {
    private final URI base;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public AgentBackend(String url) {
        base = URI.create(url);
        String host = base.getHost();
        boolean local = Set.of("127.0.0.1", "localhost", "::1").contains(host == null ? "" : host);
        if (base.getUserInfo() != null || host == null
                || !("https".equals(base.getScheme()) || ("http".equals(base.getScheme()) && local)))
            throw new IllegalArgumentException("Agent backend must use HTTPS or loopback HTTP");
    }

    public Map<String, String> view(String bearer) throws CardOperationException {
        if (bearer == null || !bearer.startsWith("Bearer ") || bearer.substring(7).isBlank())
            throw new CardOperationException("AUTHENTICATION_REQUIRED", 401, "Bạn cần đăng nhập.");
        var result = request("/api/v1/smart-cards/agent-view", bearer, null);
        if (result.getOrDefault("accountId", "").isBlank()
                || !Set.of("true", "false").contains(result.getOrDefault("inventoryRead", ""))
                || !Set.of("true", "false").contains(result.getOrDefault("cardManage", "")))
            throw invalidResponse();
        return result;
    }

    public Map<String, String> start(String username) throws CardOperationException {
        var result = request("/api/v1/auth/smart-card/start", null, Map.of("username", username));
        if (!result.getOrDefault("cardSelector", "").matches("[a-fA-F0-9]{64}")
                || result.getOrDefault("challengeId", "").isBlank() || result.getOrDefault("payload", "").isBlank())
            throw invalidResponse();
        return result;
    }

    private Map<String, String> request(String path, String bearer, Map<String, Object> body)
            throws CardOperationException {
        try {
            var builder = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(10)).header("Accept",
                    "application/json");
            if (bearer != null)
                builder.header("Authorization", bearer);
            if (body == null)
                builder.GET();
            else
                builder.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(JsonUtil.toJsonObject(body)));
            var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200)
                throw rejection(response.statusCode(), response.body());
            try {
                return JsonUtil.parseFlatObject(response.body());
            } catch (CardOperationException e) {
                throw invalidResponse();
            }
        } catch (CardOperationException e) {
            throw e;
        } catch (HttpTimeoutException e) {
            throw new CardOperationException("CARD_AUTHORIZATION_TIMEOUT", 503, "Backend kiểm tra quyền quá thời gian.",
                    e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CardOperationException("CARD_AUTHORIZATION_UNAVAILABLE", 503, "Kiểm tra quyền bị gián đoạn.", e);
        } catch (Exception e) {
            throw new CardOperationException("CARD_AUTHORIZATION_UNAVAILABLE", 503,
                    "Không kết nối được backend để kiểm tra quyền thẻ.", e);
        }
    }

    private static CardOperationException rejection(int status, String body) {
        String code = switch (status) {
        case 400 -> "VALIDATION_ERROR";
        case 401 -> "AUTHENTICATION_FAILED";
        case 403 -> "CARD_ACCESS_DENIED";
        case 410 -> "CHALLENGE_EXPIRED";
        case 429 -> "RATE_LIMITED";
        default -> "CARD_AUTHORIZATION_UNAVAILABLE";
        };
        try {
            String supplied = JsonUtil.parseFlatObject(body).get("code");
            if (Set.of("AUTHENTICATION_FAILED", "INVALID_OR_REVOKED_SESSION", "SIMULATOR_DISABLED", "CHALLENGE_EXPIRED",
                    "RATE_LIMITED", "VALIDATION_ERROR").contains(supplied == null ? "" : supplied))
                code = supplied;
        } catch (CardOperationException ignored) {
        }
        return new CardOperationException(code, status >= 500 || status < 400 ? 503 : status,
                "Backend từ chối yêu cầu hoặc chưa sẵn sàng.");
    }

    private static CardOperationException invalidResponse() {
        return new CardOperationException("CARD_BACKEND_RESPONSE_INVALID", 502,
                "Phản hồi backend không đúng giao thức thẻ.");
    }
}
