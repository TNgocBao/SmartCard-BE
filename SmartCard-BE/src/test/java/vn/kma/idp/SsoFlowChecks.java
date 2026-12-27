package vn.kma.idp;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import com.fasterxml.jackson.databind.*;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import org.springframework.boot.*;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.*;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import vn.kma.idp.auth.service.AuthService;
import vn.kma.idp.shared.*;
import vn.kma.idp.sso.SsoService;

/** Real Spring filters + H2, no external IdP, SMTP, MySQL or card data. */
public final class SsoFlowChecks {
    private MockMvc mvc;
    private Database db;
    private final ObjectMapper json = new ObjectMapper();
    private final List<Map<String, Object>> results = new ArrayList<>();
    private String admin, cookie, account;
    private int ip;
    private int initialTables;
    private static final String REDIRECT = "http://localhost:3001/auth/callback";
    private static final String LOGOUT = "http://localhost:3001/auth/logged-out";
    private static final String VERIFIER = "v".repeat(64);

    public static void main(String[] args) throws Exception {
        if (VerificationDatabase.mysql())
            NetworkIsolation.installMySqlOnly();
        else
            NetworkIsolation.install();
        var checks = new SsoFlowChecks();
        try (var context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.getEnvironment().setActiveProfiles("test");
            context.getEnvironment().getPropertySources()
                    .addFirst(new MapPropertySource("sso-isolation",
                            Map.of("spring.datasource.url",
                                    "jdbc:h2:mem:sso" + UUID.randomUUID()
                                            + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                                    "app.sso.cookie-secure", false)));
            new ConfigDataApplicationContextInitializer().initialize(context);
            VerificationDatabase.configure(context, "sso");
            context.register(IdpApplication.class);
            context.refresh();
            context.getBean(ApplicationRunner.class).run(new DefaultApplicationArguments(new String[0]));
            checks.mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(context.getBean(FilterChainProxy.class))
                    .build();
            checks.db = context.getBean(Database.class);
            try {
                checks.run(context.getBean(AuthService.class));
            } finally {
                java.nio.file.Files.createDirectories(java.nio.file.Path.of("target"));
                checks.json.writerWithDefaultPrettyPrinter().writeValue(
                        java.nio.file.Path.of("target/sso-results.json").toFile(),
                        Map.of("runtime", "MockMvc + actual Spring Security + " + VerificationDatabase.label(),
                                "schemaTables", checks.initialTables, "total", checks.results.size(), "cases",
                                checks.results));
            }
        }
        System.out.println("SSO CHECKS PASSED: " + checks.results.size());
    }

    private void check(String name, boolean success) {
        results.add(Map.of("case", name, "passed", success));
        if (!success)
            throw new AssertionError(name);
    }

    private MockHttpServletResponse request(String method, String uri, Map<String, String> params, Object body,
            String authorization, String sessionCookie, int status) throws Exception {
        var builder = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), uri);
        builder.with(req -> {
            req.setRemoteAddr("192.0.2." + (++ip % 200));
            return req;
        });
        if (body != null)
            builder.contentType("application/json").content(json.writeValueAsBytes(body));
        else if (method.equals("POST"))
            builder.contentType("application/x-www-form-urlencoded");
        if (params != null)
            params.forEach(builder::param);
        if (authorization != null)
            builder.header("Authorization", authorization);
        if (sessionCookie != null)
            builder.cookie(new Cookie("kma_sso", sessionCookie));
        var response = mvc.perform(builder).andReturn().getResponse();
        check(method + " " + uri + " -> " + status, response.getStatus() == status);
        return response;
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode manage(String method, String path, Object body, int status) throws Exception {
        return body(request(method, path, null, body, "Bearer " + admin, null, status));
    }

    private JsonNode create(String client, String type) throws Exception {
        return manage("POST", "/api/v1/sso/clients",
                Map.of("clientId", client, "clientName", "Ứng dụng " + client, "clientType", type, "redirectUris",
                        List.of(REDIRECT), "postLogoutRedirectUris", List.of(LOGOUT), "scopes",
                        List.of("openid", "profile", "email", "offline_access")),
                200);
    }

    private Map<String, String> authorization(String client) {
        return new LinkedHashMap<>(Map.of("client_id", client, "redirect_uri", REDIRECT, "response_type", "code",
                "scope", "openid profile email offline_access", "state", "state-2026", "nonce", "nonce-2026",
                "code_challenge", SsoService.pkce(VERIFIER), "code_challenge_method", "S256"));
    }

    private static Map<String, String> query(String location) {
        var result = new HashMap<String, String>();
        for (String value : URI.create(location).getRawQuery().split("&")) {
            var pair = value.split("=", 2);
            result.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
        }
        return result;
    }

    private String code(String client) throws Exception {
        var response = request("GET", "/oauth2/authorize", authorization(client), null, null, cookie, 302);
        var params = query(response.getHeader("Location"));
        check("authorize returns state and code",
                "state-2026".equals(params.get("state")) && params.containsKey("code"));
        return params.get("code");
    }

    private Map<String, String> exchange(String client, String code) {
        return new LinkedHashMap<>(Map.of("client_id", client, "grant_type", "authorization_code", "code", code,
                "redirect_uri", REDIRECT, "code_verifier", VERIFIER));
    }

    private JsonNode token(Map<String, String> form, String auth, int status) throws Exception {
        var response = request("POST", "/oauth2/token", form, null, auth, null, status);
        check("token response is not cached", "no-store".equals(response.getHeader("Cache-Control")));
        return body(response);
    }

    /**
     * Backend card proof through SSO; the RSA signer is a software fixture, not a
     * reader.
     */
    private void cardToSso() throws Exception {
        String previousCookie = cookie;
        String owner = manage("POST", "/api/v1/accounts",
                Map.of("username", "sso.card", "displayName", "SSO Card Test", "email", "card@example.invalid"), 200)
                .path("accountId").asText();
        var generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var keys = generator.generateKeyPair();
        String card = "CA00112233445566778899AABBCCDDEE";
        manage("POST", "/api/v1/accounts/" + owner + "/smart-cards",
                Map.of("cardIdentifier", card, "publicKeySpki",
                        Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()), "transport", "SIMULATOR"),
                200);
        var challenge = body(request("POST", "/api/v1/auth/smart-card/challenge", null,
                Map.of("username", "sso.card", "cardIdentifier", card), null, null, 200));
        String id = challenge.path("challengeId").asText();
        var invalid = request("POST", "/api/v1/auth/smart-card/verify", null,
                Map.of("challengeId", id, "signature", Base64.getEncoder().encodeToString(new byte[256])), null, null,
                401);
        check("invalid card proof does not set an SSO cookie", invalid.getHeader("Set-Cookie") == null);
        var signer = java.security.Signature.getInstance("SHA256withRSA");
        signer.initSign(keys.getPrivate());
        signer.update(Base64.getDecoder().decode(challenge.path("payload").asText()));
        var proof = Map.of("challengeId", id, "signature", Base64.getEncoder().encodeToString(signer.sign()));
        var login = request("POST", "/api/v1/auth/smart-card/verify", null, proof, null, null, 200);
        check("card authentication sets an HttpOnly SSO cookie",
                login.getHeader("Set-Cookie") != null && login.getHeader("Set-Cookie").contains("HttpOnly"));
        check("card authentication does not expose the SSO cookie in JSON", !body(login).has("ssoToken"));
        cookie = login.getHeader("Set-Cookie").split(";", 2)[0].substring("kma_sso=".length());
        try {
            var tokens = token(exchange("sso-demo", code("sso-demo")), null, 200);
            var me = body(request("GET", "/oauth2/userinfo", null, null,
                    "Bearer " + tokens.path("access_token").asText(), null, 200));
            check("SSO subject matches the account identified by the card", owner.equals(me.path("sub").asText()));
            request("POST", "/api/v1/auth/smart-card/verify", null, proof, null, null, 410);
            String credential = db
                    .one("SELECT id FROM credential WHERE account_id=? AND credential_type='SMART_CARD'", owner)
                    .get("id").toString();
            manage("DELETE", "/api/v1/accounts/credentials/" + credential, null, 200);
            request("GET", "/oauth2/userinfo", null, null, "Bearer " + tokens.path("access_token").asText(), null, 401);
            token(Map.of("client_id", "sso-demo", "grant_type", "refresh_token", "refresh_token",
                    tokens.path("refresh_token").asText()), null, 400);
            request("POST", "/api/v1/auth/smart-card/challenge", null,
                    Map.of("username", "sso.card", "cardIdentifier", card), null, null, 401);
        } finally {
            cookie = previousCookie;
        }
    }

    private void run(AuthService auth) throws Exception {
        initialTables = db.jdbc.queryForObject(VerificationDatabase.tableCountSql(), Integer.class);
        var login = request("POST", "/api/v1/auth/password", null,
                Map.of("username", "admin", "password", "Test-only-password-2026"), null, null, 200);
        var authenticated = body(login);
        String setCookie = login.getHeader("Set-Cookie");
        check("SSO cookie HttpOnly and SameSite=Lax",
                setCookie != null && setCookie.contains("HttpOnly") && setCookie.contains("SameSite=Lax"));
        check("raw SSO token is absent from JSON", !authenticated.has("ssoToken"));
        cookie = setCookie.split(";", 2)[0].substring("kma_sso=".length());
        check("database stores hash, not raw SSO cookie",
                db.jdbc.queryForObject("SELECT COUNT(*) FROM idp_session WHERE session_id_hash=?", Integer.class,
                        SsoService.hash(cookie)) == 1);
        account = db.one("SELECT id FROM account WHERE username='admin'").get("id").toString();
        admin = auth.createSession(account, "PASSWORD+TOTP").get("accessToken").toString();
        var discovery = body(request("GET", "/.well-known/openid-configuration", null, null, null, null, 200));
        check("discovery advertises S256 and RS256",
                discovery.path("code_challenge_methods_supported").toString().contains("S256")
                        && discovery.path("id_token_signing_alg_values_supported").toString().contains("RS256"));
        request("GET", "/api/v1/sso/clients", null, null, null, null, 401);
        var unsafe = Map.of("clientId", "unsafe", "clientName", "Unsafe", "clientType", "PUBLIC", "redirectUris",
                List.of("https://bad.example/*"));
        manage("POST", "/api/v1/sso/clients", unsafe, 400);
        var pub = create("sso-demo", "PUBLIC");
        cardToSso();
        var parallel = create("sso-parallel", "PUBLIC");
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 8; i++) {
                final int worker = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    var builder = MockMvcRequestBuilders.get("/oauth2/authorize").cookie(new Cookie("kma_sso", cookie));
                    authorization("sso-parallel").forEach(builder::param);
                    builder.with(req -> {
                        req.setRemoteAddr("198.51.100." + (worker + 1));
                        return req;
                    });
                    var response = mvc.perform(builder).andReturn().getResponse();
                    return response.getStatus() == 302 && query(response.getHeader("Location")).containsKey("code");
                }));
            }
            start.countDown();
            for (var future : futures)
                check("parallel authorization returns a valid code", future.get());
        }
        check("parallel authorization stores only one consent",
                db.jdbc.queryForObject("SELECT COUNT(*) FROM user_consent WHERE account_id=? AND application_id=?",
                        Integer.class, account, parallel.path("id").asText()) == 1);
        check("parallel authorization stores only one application session",
                db.jdbc.queryForObject("SELECT COUNT(*) FROM session_client WHERE application_id=?", Integer.class,
                        parallel.path("id").asText()) == 1);
        check("public client has no secret", !pub.has("clientSecret"));
        request("POST", "/api/v1/sso/clients", null, unsafe, "Bearer " + authenticated.path("accessToken").asText(),
                null, 403);
        var p = authorization("sso-demo");
        p.put("redirect_uri", "https://untrusted.example/callback");
        var rejected = request("GET", "/oauth2/authorize", p, null, null, cookie, 400);
        check("untrusted callback never redirects", rejected.getHeader("Location") == null);
        var loggedOut = request("GET", "/oauth2/authorize", authorization("sso-demo"), null, null, null, 302);
        check("missing SSO cookie returns to local login",
                loggedOut.getHeader("Location").startsWith("/login?return_to="));
        p = authorization("sso-demo");
        p.put("prompt", "none");
        check("prompt none does not show login",
                query(request("GET", "/oauth2/authorize", p, null, null, null, 302).getHeader("Location")).get("error")
                        .equals("login_required"));
        p = authorization("sso-demo");
        p.put("scope", "openid admin");
        check("ungranted scope rejected",
                query(request("GET", "/oauth2/authorize", p, null, null, cookie, 302).getHeader("Location"))
                        .get("error").equals("invalid_scope"));
        p = authorization("sso-demo");
        p.remove("code_challenge");
        check("PKCE is required",
                query(request("GET", "/oauth2/authorize", p, null, null, cookie, 302).getHeader("Location"))
                        .get("error").equals("invalid_request"));
        String code = code("sso-demo");
        var wrong = exchange("sso-demo", code);
        wrong.put("code_verifier", "x".repeat(64));
        check("wrong verifier rejected", token(wrong, null, 400).path("error").asText().equals("invalid_grant"));
        var issued = token(exchange("sso-demo", code), null, 200);
        String access = issued.path("access_token").asText(), refresh = issued.path("refresh_token").asText();
        var claims = SignedJWT.parse(issued.path("id_token").asText()).getJWTClaimsSet();
        check("ID token carries correct audience, nonce and at_hash", claims.getAudience().equals(List.of("sso-demo"))
                && claims.getStringClaim("nonce").equals("nonce-2026") && claims.getStringClaim("at_hash") != null);
        check("OIDC token is not an internal API token",
                body(request("GET", "/api/v1/me", null, null, "Bearer " + access, null, 401)).path("code").asText()
                        .equals("INVALID_OR_REVOKED_SESSION"));
        request("GET", "/oauth2/userinfo", null, null, "Bearer " + authenticated.path("accessToken").asText(), null,
                401);
        request("GET", "/oauth2/userinfo", null, null, "Bearer " + issued.path("id_token").asText(), null, 401);
        check("userinfo returns matching subject",
                body(request("GET", "/oauth2/userinfo", null, null, "Bearer " + access, null, 200)).path("sub").asText()
                        .equals(account));
        String person = db.insert("person", Map.of("display_name", "SSO ordinary user", "status", "ACTIVE"));
        String identity = db.insert("identity",
                Map.of("person_id", person, "subject_id", Database.id(), "identity_type", "STAFF", "status", "ACTIVE"));
        String ordinary = db.insert("account", Map.of("identity_id", identity, "username", "sso-ordinary", "status",
                "ACTIVE", "is_locked", false, "failed_login_attempts", 0));
        String ordinaryToken = auth.createSession(ordinary, "PASSWORD+TOTP").get("accessToken").toString();
        request("GET", "/api/v1/sso/clients", null, null, "Bearer " + ordinaryToken, null, 403);
        request("DELETE", "/api/v1/me/consents/" + pub.path("id").asText(), null, null, "Bearer " + ordinaryToken, null,
                200);
        request("GET", "/oauth2/userinfo", null, null, "Bearer " + access, null, 200);
        request("POST", "/api/v1/auth/refresh", null, Map.of("refreshToken", refresh), null, null, 401);
        token(exchange("sso-demo", code), null, 400);
        request("GET", "/oauth2/userinfo", null, null, "Bearer " + access, null, 401);
        token(Map.of("client_id", "sso-demo", "grant_type", "refresh_token", "refresh_token", refresh), null, 400);
        var next = token(exchange("sso-demo", code("sso-demo")), null, 200);
        request("GET", "/oauth2/userinfo", null, null, "Bearer " + access, null, 401);
        var refreshForm = new HashMap<>(Map.of("client_id", "sso-demo", "grant_type", "refresh_token", "refresh_token",
                next.path("refresh_token").asText()));
        var expanded = new HashMap<>(refreshForm);
        expanded.put("scope", "openid phone");
        token(expanded, null, 400);
        refreshForm.put("scope", "openid profile");
        var rotated = token(refreshForm, null, 200);
        check("refresh scope narrows", rotated.path("scope").asText().equals("openid profile"));
        check("narrowed scope stops offline refresh", !rotated.has("refresh_token"));
        token(refreshForm, null, 400);
        var full = token(exchange("sso-demo", code("sso-demo")), null, 200);
        var fullRefresh = Map.of("client_id", "sso-demo", "grant_type", "refresh_token", "refresh_token",
                full.path("refresh_token").asText());
        var fullRotated = token(fullRefresh, null, 200);
        check("refresh rotation returns a new token",
                !full.path("refresh_token").asText().equals(fullRotated.path("refresh_token").asText()));
        token(fullRefresh, null, 400);
        token(Map.of("client_id", "sso-demo", "grant_type", "refresh_token", "refresh_token",
                fullRotated.path("refresh_token").asText()), null, 400);
        String expired = code("sso-demo");
        db.jdbc.update("UPDATE authorization_code SET expires_at=? WHERE code_hash=?",
                Time.format(Instant.now().minusSeconds(1)), SsoService.hash(expired));
        token(exchange("sso-demo", expired), null, 400);
        var conf = create("sso-conf", "CONFIDENTIAL");
        String secret = conf.path("clientSecret").asText();
        check("confidential secret returned once", secret.length() >= 43);
        check("secret stored as hash",
                !db.one("SELECT secret_hash FROM client_credential WHERE application_id=? AND status='ACTIVE'",
                        conf.path("id").asText()).get("secret_hash").equals(secret));
        check("secret absent in client detail",
                !manage("GET", "/api/v1/sso/clients/" + conf.path("id").asText(), null, 200).has("clientSecret"));
        String basic = "Basic "
                + Base64.getEncoder().encodeToString(("sso-conf:" + secret).getBytes(StandardCharsets.UTF_8));
        String confCode = code("sso-conf");
        token(exchange("sso-conf", confCode), "Basic "
                + Base64.getEncoder().encodeToString(("sso-conf:" + "Đ".repeat(60)).getBytes(StandardCharsets.UTF_8)),
                401);
        token(exchange("sso-conf", confCode),
                "Basic " + Base64.getEncoder().encodeToString("sso-conf:wrong".getBytes(StandardCharsets.UTF_8)), 401);
        var confToken = token(exchange("sso-conf", confCode), basic, 200);
        var introspected = body(request("POST", "/oauth2/introspect",
                Map.of("token", confToken.path("access_token").asText()), null, basic, null, 200));
        check("introspection recognizes own access token", introspected.path("active").asBoolean());
        check("introspection unknown token inactive",
                !body(request("POST", "/oauth2/introspect", Map.of("token", "unknown"), null, basic, null, 200))
                        .path("active").asBoolean());
        request("POST", "/oauth2/introspect", Map.of("client_id", "sso-demo", "token", "unknown"), null, null, null,
                401);
        request("POST", "/oauth2/revoke", Map.of("token", confToken.path("refresh_token").asText()), null, basic, null,
                200);
        token(Map.of("client_id", "sso-conf", "grant_type", "refresh_token", "refresh_token",
                confToken.path("refresh_token").asText()), basic, 400);
        check("consent recorded", manage("GET", "/api/v1/me/consents", null, 200).path("data").size() >= 2);
        request("DELETE", "/api/v1/me/consents/" + conf.path("id").asText(), null, null, "Bearer " + admin, null, 200);
        request("GET", "/oauth2/userinfo", null, null, "Bearer " + confToken.path("access_token").asText(), null, 401);
        var logoutToken = token(exchange("sso-demo", code("sso-demo")), null, 200);
        var logoutForm = Map.of("id_token_hint", logoutToken.path("id_token").asText(), "post_logout_redirect_uri",
                LOGOUT, "state", "logout-state");
        var badLogout = new HashMap<>(logoutForm);
        badLogout.put("post_logout_redirect_uri", "https://untrusted.example/");
        request("GET", "/oauth2/logout", badLogout, null, null, cookie, 400);
        var logged = request("GET", "/oauth2/logout", logoutForm, null, null, cookie, 302);
        check("logout clears cookie and preserves state", logged.getHeader("Set-Cookie").contains("Max-Age=0")
                && query(logged.getHeader("Location")).get("state").equals("logout-state"));
        request("GET", "/oauth2/userinfo", null, null, "Bearer " + logoutToken.path("access_token").asText(), null,
                401);
        var newSecret = manage("POST", "/api/v1/sso/clients/" + conf.path("id").asText() + "/rotate-secret", Map.of(),
                200);
        check("secret rotation changes value", !newSecret.path("clientSecret").asText().equals(secret));
        request("POST", "/oauth2/introspect", Map.of("token", "unknown"), null, basic, null, 401);
        check("partial PATCH preserves client identity",
                manage("PATCH", "/api/v1/sso/clients/" + conf.path("id").asText(),
                        Map.of("clientName", "Ứng dụng đã cập nhật"), 200).path("client_id").asText()
                        .equals("sso-conf"));
        request("DELETE", "/api/v1/sso/clients/" + conf.path("id").asText(), null, null, "Bearer " + admin, null, 200);
        request("GET", "/oauth2/authorize", authorization("sso-conf"), null, null, cookie, 401);
        var internalLogout = request("POST", "/api/v1/logout", null, Map.of(), "Bearer " + admin, cookie, 200);
        check("internal logout clears SSO cookie", internalLogout.getHeaders("Set-Cookie").stream()
                .anyMatch(value -> value.contains("kma_sso=") && value.contains("Max-Age=0")));
        check("SSO preserves the existing physical schema", initialTables > 40
                && db.jdbc.queryForObject(VerificationDatabase.tableCountSql(), Integer.class) == initialTables);
    }
}
