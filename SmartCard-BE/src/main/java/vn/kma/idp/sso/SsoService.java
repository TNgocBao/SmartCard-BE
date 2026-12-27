package vn.kma.idp.sso;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;
import com.nimbusds.jwt.JWTClaimsSet;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.kma.idp.auth.service.AuthService;
import vn.kma.idp.shared.*;

@Service
public class SsoService {
    private final SsoRepository repository;
    private final OidcTokens tokens;
    private final BCryptPasswordEncoder passwords;
    private final AuthService auth;
    private static final SecureRandom RANDOM = new SecureRandom();

    public SsoService(SsoRepository repository, OidcTokens tokens, BCryptPasswordEncoder passwords, AuthService auth) {
        this.repository = repository;
        this.tokens = tokens;
        this.passwords = passwords;
        this.auth = auth;
    }

    public Map<String, Object> discovery() {
        String issuer = tokens.issuer();
        return Map.ofEntries(Map.entry("issuer", issuer),
                Map.entry("authorization_endpoint", issuer + "/oauth2/authorize"),
                Map.entry("token_endpoint", issuer + "/oauth2/token"),
                Map.entry("userinfo_endpoint", issuer + "/oauth2/userinfo"),
                Map.entry("jwks_uri", issuer + "/oauth2/jwks"),
                Map.entry("end_session_endpoint", issuer + "/oauth2/logout"),
                Map.entry("introspection_endpoint", issuer + "/oauth2/introspect"),
                Map.entry("revocation_endpoint", issuer + "/oauth2/revoke"),
                Map.entry("response_types_supported", List.of("code")),
                Map.entry("subject_types_supported", List.of("public")),
                Map.entry("id_token_signing_alg_values_supported", List.of("RS256")),
                Map.entry("code_challenge_methods_supported", List.of("S256")),
                Map.entry("grant_types_supported", List.of("authorization_code", "refresh_token")),
                Map.entry("token_endpoint_auth_methods_supported",
                        List.of("none", "client_secret_basic", "client_secret_post")),
                Map.entry("scopes_supported", SsoClientService.STANDARD_SCOPES),
                Map.entry("claims_supported", List.of("sub", "iss", "aud", "exp", "iat", "nonce", "auth_time", "amr",
                        "acr", "name", "preferred_username", "email", "phone_number")));
    }

    @Transactional
    public String authorize(Map<String, String> request, String cookie) {
        var client = repository.client(required(request, "client_id"));
        String app = client.get("id").toString(), redirect = required(request, "redirect_uri");
        if (repository.database().jdbc.queryForObject(
                "SELECT COUNT(*) FROM client_redirect_uri WHERE application_id=? AND redirect_uri=? AND is_active=true",
                Integer.class, app, redirect) != 1)
            throw new SsoException("invalid_request"); // Never redirect to an untrusted URI.
        String state = request.getOrDefault("state", "");
        try {
            if (!"code".equals(required(request, "response_type")))
                throw new SsoException("unsupported_response_type");
            if (!enabled(app, "authorization_code"))
                throw new SsoException("unauthorized_client");
            var scopes = scope(request.getOrDefault("scope", "openid"));
            if (!scopes.contains("openid") || !repository.scopes(app).containsAll(scopes))
                throw new SsoException("invalid_scope");
            String challenge = required(request, "code_challenge");
            if (!"S256".equals(request.get("code_challenge_method")) || !challenge.matches("[A-Za-z0-9_-]{43}"))
                throw new SsoException("invalid_request");
            if (state.length() > 512 || request.getOrDefault("nonce", "").length() > 255)
                throw new SsoException("invalid_request");
            String prompt = request.getOrDefault("prompt", "");
            if (!Set.of("", "none", "login", "consent").contains(prompt))
                throw new SsoException("invalid_request");
            if (prompt.equals("consent"))
                throw new SsoException("consent_required"); // Explicit consent UI is not implemented.
            var session = repository.sessionByCookie(cookie);
            boolean stale = false;
            if (request.containsKey("max_age")) {
                String age = request.get("max_age");
                if (!age.matches("[0-9]{1,8}"))
                    throw new SsoException("invalid_request");
                stale = session != null && Instant.parse(session.get("authenticated_at").toString())
                        .plusSeconds(Long.parseLong(age)).isBefore(Instant.now());
            }
            if (session == null || prompt.equals("login") || stale) {
                if (prompt.equals("none"))
                    throw new SsoException("login_required");
                var next = new LinkedHashMap<>(request);
                if (prompt.equals("login"))
                    next.remove("prompt");
                if ("0".equals(next.get("max_age")))
                    next.remove("max_age");
                return "/login?return_to=" + encode(redirect("/oauth2/authorize", next));
            }
            repository.grantConsent(session, app, scopes); // Only administrator-registered, trusted internal clients.
            repository.join(session.get("id").toString(), app);
            String code = opaque();
            String id = repository.database().insert("authorization_code",
                    Map.of("application_id", app, "account_id", session.get("account_id"), "session_id",
                            session.get("id"), "code_hash", hash(code), "redirect_uri", redirect, "nonce",
                            request.getOrDefault("nonce", ""), "code_challenge", challenge, "code_challenge_method",
                            "S256", "expires_at", Time.format(Instant.now().plusSeconds(120)), "created_at",
                            Database.now()));
            repository.storeScopes("authorization_code_scope", "authorization_code_id", id, scopes);
            repository.database().audit(session.get("account_id").toString(), "sso.authorize", "application", app,
                    "SUCCESS");
            return redirect(redirect, Map.of("code", code, "state", state));
        } catch (SsoException e) {
            return redirect(redirect, Map.of("error", e.error, "state", state));
        }
    }

    @Transactional(noRollbackFor = SsoException.class)
    public Map<String, Object> token(Map<String, String> form, String authorization) {
        var client = authenticate(form, authorization);
        String app = client.get("id").toString(), grant = required(form, "grant_type");
        if (!Set.of("authorization_code", "refresh_token").contains(grant))
            throw new SsoException("unsupported_grant_type");
        if (!enabled(app, grant))
            throw new SsoException("unauthorized_client");
        String table = grant.equals("authorization_code") ? "authorization_code" : "refresh_token";
        String column = grant.equals("authorization_code") ? "code_hash" : "token_hash";
        String raw = required(form, grant.equals("authorization_code") ? "code" : "refresh_token");
        var rows = repository.database().jdbc.queryForList(
                "SELECT * FROM " + table + " WHERE " + column + "=? AND application_id=? FOR UPDATE", hash(raw), app);
        if (rows.size() != 1)
            throw new SsoException("invalid_grant");
        var record = rows.getFirst();
        if (grant.equals("authorization_code")) {
            String verifier = required(form, "code_verifier");
            if (!verifier.matches("[A-Za-z0-9._~-]{43,128}") || !pkce(verifier).equals(record.get("code_challenge"))
                    || !required(form, "redirect_uri").equals(record.get("redirect_uri")))
                throw new SsoException("invalid_grant");
        }
        if (record.get("consumed_at") != null) {
            if (grant.equals("refresh_token"))
                repository.database().jdbc.update(
                        "UPDATE refresh_token SET status='REVOKED',revoked_at=? WHERE family_id=?", Database.now(),
                        record.get("family_id"));
            else
                repository.revokeApplicationSession(record.get("session_id").toString(), app);
            repository.database().audit(record.get("account_id").toString(), "sso.token.reuse", "application", app,
                    "FAILURE");
            throw new SsoException("invalid_grant");
        }
        if (SsoRepository.expired(record.get("expires_at"))
                || grant.equals("refresh_token") && !"ACTIVE".equals(record.get("status")))
            throw new SsoException("invalid_grant");
        var session = repository.session(record.get("session_id").toString());
        var scopes = repository.loadScopes(table + "_scope", table + "_id", record.get("id").toString());
        if (grant.equals("refresh_token") && form.containsKey("scope")) {
            var narrowed = scope(form.get("scope"));
            if (!scopes.containsAll(narrowed) || !narrowed.contains("openid"))
                throw new SsoException("invalid_scope");
            scopes = narrowed;
        }
        if (!repository.scopes(app).containsAll(scopes))
            throw new SsoException("invalid_scope");
        session = new LinkedHashMap<>(session);
        session.put("_client_link", repository.link(session.get("id").toString(), app));
        int changed = repository.database().jdbc.update("UPDATE " + table + " SET consumed_at=?"
                + (grant.equals("refresh_token") ? ",status='ROTATED'" : "") + " WHERE id=? AND consumed_at IS NULL",
                Database.now(), record.get("id"));
        if (changed != 1)
            throw new SsoException("invalid_grant");
        String access = tokens.issue("access", session, client.get("client_id").toString(), scopes, null, null,
                Map.of());
        String id = tokens.issue("id", session, client.get("client_id").toString(), scopes,
                grant.equals("authorization_code") ? Objects.toString(record.get("nonce"), "") : null, access,
                repository.profile(session.get("account_id").toString(), scopes));
        var result = new LinkedHashMap<String, Object>();
        result.put("access_token", access);
        result.put("id_token", id);
        result.put("expires_in", 300);
        result.put("token_type", "Bearer");
        result.put("scope", String.join(" ", scopes));
        if (scopes.contains("offline_access") && enabled(app, "refresh_token")) {
            String next = opaque();
            String nextId = repository.database().insert("refresh_token",
                    Map.of("application_id", app, "account_id", session.get("account_id"), "session_id",
                            session.get("id"), "token_hash", hash(next), "family_id",
                            grant.equals("refresh_token") ? record.get("family_id") : Database.id(), "status", "ACTIVE",
                            "issued_at", Database.now(), "expires_at", session.get("expires_at")));
            repository.storeScopes("refresh_token_scope", "refresh_token_id", nextId, scopes);
            if (grant.equals("refresh_token"))
                repository.database().jdbc.update("UPDATE refresh_token SET replaced_by_token_id=? WHERE id=?", nextId,
                        record.get("id"));
            result.put("refresh_token", next);
        }
        repository.database().audit(session.get("account_id").toString(),
                grant.equals("refresh_token") ? "sso.refresh" : "sso.token", "application", app, "SUCCESS");
        return result;
    }

    Map<String, Object> authenticate(Map<String, String> form, String header) {
        String id = form.get("client_id"), secret = form.get("client_secret");
        if (header != null) {
            try {
                if (!header.startsWith("Basic ") || secret != null)
                    throw new IllegalArgumentException();
                String decoded = new String(Base64.getDecoder().decode(header.substring(6)), StandardCharsets.UTF_8);
                int split = decoded.indexOf(':');
                String basicId = java.net.URLDecoder.decode(decoded.substring(0, split), StandardCharsets.UTF_8);
                if (id != null && !id.equals(basicId))
                    throw new IllegalArgumentException();
                id = basicId;
                secret = java.net.URLDecoder.decode(decoded.substring(split + 1), StandardCharsets.UTF_8);
            } catch (RuntimeException e) {
                throw new SsoException("invalid_client", 401);
            }
        }
        var client = repository.client(id == null ? "" : id);
        if (client.get("client_type").equals("PUBLIC")) {
            if (secret != null || header != null)
                throw new SsoException("invalid_client", 401);
        } else {
            var rows = repository.database().jdbc.queryForList(
                    "SELECT secret_hash,expires_at FROM client_credential WHERE application_id=? AND status='ACTIVE' AND credential_type='CLIENT_SECRET'",
                    client.get("id"));
            final String supplied = secret;
            if (supplied == null || supplied.getBytes(StandardCharsets.UTF_8).length > 72
                    || rows.stream().noneMatch(
                            row -> (row.get("expires_at") == null || !SsoRepository.expired(row.get("expires_at")))
                                    && passwords.matches(supplied, row.get("secret_hash").toString())))
                throw new SsoException("invalid_client", 401);
        }
        return client;
    }

    private boolean enabled(String app, String grant) {
        return repository.database().jdbc.queryForObject(
                "SELECT COUNT(*) FROM client_grant_type WHERE application_id=? AND grant_type=? AND is_enabled=true",
                Integer.class, app, grant) == 1;
    }

    JWTClaimsSet access(String raw) {
        try {
            var claims = tokens.verify(raw, "access", false);
            var client = repository.client(claims.getStringClaim("client_id"));
            var session = repository.session(claims.getStringClaim("sid"));
            if (!claims.getSubject().equals(session.get("account_id"))
                    || !repository.link(claims.getStringClaim("sid"), client.get("id").toString())
                            .equals(claims.getStringClaim("scid")))
                throw new SsoException("invalid_token", 401);
            return claims;
        } catch (org.springframework.dao.DataAccessException e) {
            throw e;
        } catch (Exception e) {
            throw new SsoException("invalid_token", 401);
        }
    }

    public Object userInfo(String raw) {
        var claims = access(raw);
        try {
            return repository.profile(claims.getSubject(), scope(claims.getStringClaim("scope")));
        } catch (java.text.ParseException e) {
            throw new SsoException("invalid_token", 401);
        }
    }

    public Object introspect(Map<String, String> form, String header) {
        var client = authenticate(form, header);
        if (!client.get("client_type").equals("CONFIDENTIAL"))
            throw new SsoException("invalid_client", 401);
        String raw = required(form, "token");
        try {
            var claims = access(raw);
            if (!claims.getAudience().contains(client.get("client_id")))
                return Map.of("active", false);
            return Map.of("active", true, "sub", claims.getSubject(), "client_id", client.get("client_id"), "exp",
                    claims.getExpirationTime().toInstant().getEpochSecond(), "scope", claims.getStringClaim("scope"));
        } catch (SsoException | java.text.ParseException e) {
            var rows = repository.database().jdbc.queryForList(
                    "SELECT * FROM refresh_token WHERE token_hash=? AND application_id=? AND status='ACTIVE' AND consumed_at IS NULL",
                    hash(raw), client.get("id"));
            if (rows.size() != 1 || SsoRepository.expired(rows.getFirst().get("expires_at")))
                return Map.of("active", false);
            try {
                repository.session(rows.getFirst().get("session_id").toString());
            } catch (SsoException invalid) {
                return Map.of("active", false);
            }
            return Map.of("active", true, "sub", rows.getFirst().get("account_id"), "client_id",
                    client.get("client_id"));
        }
    }

    @Transactional
    public void revoke(Map<String, String> form, String header) {
        var client = authenticate(form, header);
        String raw = required(form, "token");
        var rows = repository.database().jdbc.queryForList(
                "SELECT family_id FROM refresh_token WHERE token_hash=? AND application_id=?", hash(raw),
                client.get("id"));
        if (!rows.isEmpty())
            repository.database().jdbc.update(
                    "UPDATE refresh_token SET status='REVOKED',revoked_at=? WHERE family_id=?", Database.now(),
                    rows.getFirst().get("family_id"));
        try {
            var claims = access(raw);
            if (claims.getAudience().contains(client.get("client_id")))
                repository.revokeApplicationSession(claims.getStringClaim("sid"), client.get("id").toString());
        } catch (SsoException | java.text.ParseException ignored) {
        }
    }

    @Transactional
    public String logout(Map<String, String> request, String cookie) {
        // A signed RP hint prevents arbitrary cross-site GETs from logging out a cookie
        // session.
        var hint = tokens.verify(required(request, "id_token_hint"), "id", true);
        try {
            var client = repository.client(hint.getStringClaim("client_id"));
            String target = required(request, "post_logout_redirect_uri");
            if (repository.database().jdbc.queryForObject(
                    "SELECT COUNT(*) FROM client_logout_uri WHERE application_id=? AND post_logout_redirect_uri=? AND is_active=true",
                    Integer.class, client.get("id"), target) != 1)
                throw new SsoException("invalid_request");
            var browserSession = repository.sessionByCookie(cookie);
            if (browserSession != null && !browserSession.get("id").equals(hint.getStringClaim("sid")))
                throw new SsoException("invalid_request");
            auth.revokeSession(hint.getStringClaim("sid"));
            repository.database().jdbc.update("UPDATE session_client SET logged_out_at=? WHERE session_id=?",
                    Database.now(), hint.getStringClaim("sid"));
            return redirect(target, Map.of("state", request.getOrDefault("state", "")));
        } catch (java.text.ParseException e) {
            throw new SsoException("invalid_request");
        }
    }

    public Object consents(String account) {
        var rows = repository.database().jdbc.queryForList(
                "SELECT c.id,c.application_id,a.client_name,c.status,c.granted_at,c.revoked_at FROM user_consent c JOIN application a ON a.id=c.application_id WHERE c.account_id=?",
                account);
        for (var row : rows)
            row.put("scopes", repository.loadScopes("user_consent_scope", "user_consent_id", row.get("id").toString()));
        return Map.of("data", rows);
    }

    @Transactional
    public void revokeConsent(String account, String app) {
        repository.database().jdbc.update(
                "UPDATE user_consent SET status='REVOKED',revoked_at=? WHERE account_id=? AND application_id=?",
                Database.now(), account, app);
        repository.database().jdbc.update(
                "UPDATE refresh_token SET status='REVOKED',revoked_at=? WHERE account_id=? AND application_id=?",
                Database.now(), account, app);
        repository.database().jdbc.update(
                "UPDATE authorization_code SET consumed_at=? WHERE account_id=? AND application_id=? AND consumed_at IS NULL",
                Database.now(), account, app);
        repository.database().jdbc.update(
                "UPDATE session_client SET logged_out_at=? WHERE application_id=? AND session_id IN (SELECT id FROM idp_session WHERE account_id=?)",
                Database.now(), app, account);
        repository.database().audit(account, "sso.consent.revoke", "application", app, "SUCCESS");
    }

    static Set<String> scope(String raw) {
        if (raw == null || raw.length() > 512 || !raw.matches("[a-z_]+(?: [a-z_]+)*"))
            throw new SsoException("invalid_scope");
        return new LinkedHashSet<>(List.of(raw.split(" ")));
    }

    static String required(Map<String, String> input, String field) {
        String value = input.get(field);
        if (value == null || value.isBlank() || value.length() > 16384)
            throw new SsoException("invalid_request");
        return value;
    }

    public static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hash(String value) {
        return HexFormat.of().formatHex(digest(value));
    }

    public static String pkce(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest(value));
    }

    static String opaque() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    static String redirect(String uri, Map<String, String> params) {
        return uri + (uri.contains("?") ? "&" : "?")
                + params.entrySet().stream().map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                        .collect(java.util.stream.Collectors.joining("&"));
    }
}
