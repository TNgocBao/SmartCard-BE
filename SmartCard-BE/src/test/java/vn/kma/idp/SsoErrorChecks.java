package vn.kma.idp;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.*;
import vn.kma.idp.sso.*;

/**
 * MVC-only protocol/UI regression. No database, external sockets or
 * credentials.
 */
public final class SsoErrorChecks {
    private static final List<Map<String, Object>> results = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        NetworkIsolation.install();
        results.clear();
        var mvc = MockMvcBuilders.standaloneSetup(new Routes()).setControllerAdvice(new SsoExceptionHandler()).build();
        for (String path : List.of("/oauth2/authorize", "/oauth2/logout")) {
            var json = mvc.perform(MockMvcRequestBuilders.get(path).accept(MediaType.APPLICATION_JSON)).andReturn()
                    .getResponse();
            check(path + " retains protocol error status", json.getStatus() == 401);
            check(path + " never opens browser Basic authentication", json.getHeader("WWW-Authenticate") == null);
            check(path + " keeps JSON for protocol callers", "invalid_client"
                    .equals(new ObjectMapper().readTree(json.getContentAsByteArray()).path("error").asText()));
            var html = mvc.perform(MockMvcRequestBuilders.get(path).accept(MediaType.TEXT_HTML)
                    .param("client_id", "<script>alert(1)</script>")
                    .param("redirect_uri", "https://untrusted.invalid/")).andReturn().getResponse();
            String body = html.getContentAsString(StandardCharsets.UTF_8);
            check(path + " serves a Vietnamese browser error page", html.getStatus() == 401
                    && body.contains("Ứng dụng chưa được đăng ký") && html.getContentType().startsWith("text/html"));
            check(path + " browser error has no authentication challenge", html.getHeader("WWW-Authenticate") == null);
            check(path + " does not reflect untrusted client or redirect",
                    !body.contains("<script>") && !body.contains("untrusted.invalid"));
            check(path + " does not redirect an unregistered client", html.getHeader("Location") == null);
            check(path + " error is not cached", "no-store".equals(html.getHeader("Cache-Control")));
        }
        for (String path : List.of("/oauth2/token", "/oauth2/introspect", "/oauth2/revoke")) {
            var response = mvc.perform(MockMvcRequestBuilders.post(path).accept(MediaType.TEXT_HTML)).andReturn()
                    .getResponse();
            check(path + " preserves client authentication challenge", response.getStatus() == 401
                    && "Basic realm=\"SmartCard OIDC\"".equals(response.getHeader("WWW-Authenticate")));
            check(path + " remains JSON despite browser Accept",
                    response.getContentType().startsWith("application/json"));
        }
        var userInfo = mvc.perform(MockMvcRequestBuilders.get("/oauth2/userinfo")).andReturn().getResponse();
        check("UserInfo retains Bearer challenge", userInfo.getStatus() == 401
                && "Bearer error=\"invalid_token\"".equals(userInfo.getHeader("WWW-Authenticate")));
        Files.createDirectories(Path.of("target"));
        new ObjectMapper().writerWithDefaultPrettyPrinter()
                .writeValue(Path.of("target/sso-error-results.json").toFile(), Map.of("runtime",
                        "Standalone MockMvc; networking prohibited", "total", results.size(), "cases", results));
        System.out.println("SSO ERROR CHECKS PASSED: " + results.size());
    }

    private static void check(String name, boolean passed) {
        results.add(Map.of("case", name, "passed", passed));
        if (!passed)
            throw new AssertionError(name);
    }

    @RestController
    public static final class Routes {
        @GetMapping({ "/oauth2/authorize", "/oauth2/logout" })
        public Object authorize() {
            throw new SsoException("invalid_client", 401);
        }

        @PostMapping({ "/oauth2/token", "/oauth2/introspect", "/oauth2/revoke" })
        public Object token() {
            throw new SsoException("invalid_client", 401);
        }

        @GetMapping("/oauth2/userinfo")
        public Object userInfo() {
            throw new SsoException("invalid_token", 401);
        }
    }
}
