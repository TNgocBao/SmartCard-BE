package vn.kma.idp.sso;

import java.net.URI;
import java.util.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.kma.idp.security.UserPrincipal;
import vn.kma.idp.shared.*;

@Service
public class SsoClientService {
    public static final Set<String> STANDARD_SCOPES = Set.of("openid", "profile", "email", "phone", "offline_access");
    private final SsoRepository repository;
    private final BCryptPasswordEncoder passwords;

    public record Input(String clientId, String clientName, String clientType, List<String> redirectUris,
            List<String> postLogoutRedirectUris, List<String> scopes, Boolean requirePkce, String status) {
    }

    public SsoClientService(SsoRepository repository, BCryptPasswordEncoder passwords) {
        this.repository = repository;
        this.passwords = passwords;
    }

    public Object list() {
        return Map.of("data", repository.database().jdbc.queryForList(
                "SELECT id,client_id,client_name,client_type,require_pkce,status FROM application WHERE protocol='OIDC' ORDER BY client_name"));
    }

    public Map<String, Object> detail(String id) {
        var db = repository.database();
        var item = new LinkedHashMap<>(db.one(
                "SELECT id,client_id,client_name,client_type,require_pkce,status FROM application WHERE id=? AND protocol='OIDC'",
                id));
        item.put("redirectUris",
                db.jdbc.queryForList(
                        "SELECT redirect_uri FROM client_redirect_uri WHERE application_id=? AND is_active=true",
                        String.class, id));
        item.put("postLogoutRedirectUris", db.jdbc.queryForList(
                "SELECT post_logout_redirect_uri FROM client_logout_uri WHERE application_id=? AND is_active=true",
                String.class, id));
        item.put("scopes", repository.scopes(id));
        return item;
    }

    @Transactional
    public Map<String, Object> save(UserPrincipal actor, String id, Input input) {
        if (input == null)
            throw new ApiException(400, "VALIDATION_ERROR");
        if (id != null) {
            var previous = detail(id);
            input = new Input(input.clientId() == null ? previous.get("client_id").toString() : input.clientId(),
                    input.clientName() == null ? previous.get("client_name").toString() : input.clientName(),
                    input.clientType() == null ? previous.get("client_type").toString() : input.clientType(),
                    input.redirectUris() == null ? strings(previous.get("redirectUris")) : input.redirectUris(),
                    input.postLogoutRedirectUris() == null ? strings(previous.get("postLogoutRedirectUris"))
                            : input.postLogoutRedirectUris(),
                    input.scopes() == null ? strings(previous.get("scopes")) : input.scopes(), true,
                    input.status() == null ? previous.get("status").toString() : input.status());
        }
        if (input.clientId() == null || !input.clientId().matches("[A-Za-z0-9][A-Za-z0-9._-]{2,63}")
                || input.clientId().equals("kma-idp-api") || input.clientName() == null || input.clientName().isBlank()
                || input.clientName().length() > 128
                || !Set.of("PUBLIC", "CONFIDENTIAL").contains(Objects.toString(input.clientType(), "")))
            throw new ApiException(400, "SSO_CLIENT_INVALID");
        var redirects = validateUris(input.redirectUris(), true);
        var logouts = validateUris(input.postLogoutRedirectUris(), false);
        var scopes = input.scopes() == null ? List.of("openid", "profile", "email") : input.scopes();
        if (scopes.size() > 10 || scopes.stream().anyMatch(Objects::isNull) || !scopes.contains("openid")
                || !STANDARD_SCOPES.containsAll(scopes) || new HashSet<>(scopes).size() != scopes.size())
            throw new ApiException(400, "SSO_SCOPE_INVALID");
        String status = input.status() == null ? "ACTIVE" : input.status();
        if (!Set.of("ACTIVE", "DISABLED").contains(status))
            throw new ApiException(400, "SSO_CLIENT_INVALID");
        boolean fresh = id == null;
        var db = repository.database();
        if (fresh)
            id = db.insert("application",
                    Map.of("client_id", input.clientId(), "client_name", input.clientName().trim(), "client_type",
                            input.clientType(), "protocol", "OIDC", "client_auth_method",
                            input.clientType().equals("PUBLIC") ? "none" : "client_secret_basic", "require_pkce", true,
                            "status", status, "created_at", Database.now()));
        else {
            var old = detail(id);
            if (!old.get("client_id").equals(input.clientId()) || !old.get("client_type").equals(input.clientType()))
                throw new ApiException(400, "SSO_CLIENT_IMMUTABLE");
            db.jdbc.update("UPDATE application SET client_name=?,status=?,require_pkce=true,updated_at=? WHERE id=?",
                    input.clientName().trim(), status, Database.now(), id);
            // A configuration change invalidates previous authorizations before
            // re-granting.
            revoke(id);
        }
        db.jdbc.update("DELETE FROM client_redirect_uri WHERE application_id=?", id);
        db.jdbc.update("DELETE FROM client_logout_uri WHERE application_id=?", id);
        db.jdbc.update("DELETE FROM application_scope WHERE application_id=?", id);
        db.jdbc.update("DELETE FROM client_grant_type WHERE application_id=?", id);
        for (String uri : redirects)
            db.insert("client_redirect_uri",
                    Map.of("application_id", id, "redirect_uri", uri, "is_active", true, "created_at", Database.now()));
        for (String uri : logouts)
            db.insert("client_logout_uri",
                    Map.of("application_id", id, "post_logout_redirect_uri", uri, "is_active", true));
        for (String scope : scopes) {
            var rows = db.jdbc.queryForList("SELECT id FROM oidc_scope WHERE scope_name=?", scope);
            String scopeId = rows.isEmpty()
                    ? db.insert("oidc_scope",
                            Map.of("scope_name", scope, "description", scope, "is_standard", true, "is_active", true))
                    : rows.getFirst().get("id").toString();
            db.insert("application_scope", Map.of("application_id", id, "scope_id", scopeId, "status", "ACTIVE",
                    "is_default", true, "is_required", scope.equals("openid")));
        }
        for (String grant : scopes.contains("offline_access") ? List.of("authorization_code", "refresh_token")
                : List.of("authorization_code"))
            db.insert("client_grant_type", Map.of("application_id", id, "grant_type", grant, "is_enabled", true));
        String secret = fresh && status.equals("ACTIVE") && input.clientType().equals("CONFIDENTIAL") ? rotateSecret(id)
                : null;
        if (status.equals("DISABLED"))
            db.jdbc.update("UPDATE client_credential SET status='REVOKED',revoked_at=? WHERE application_id=?",
                    Database.now(), id);
        db.audit(actor.accountId(), fresh ? "sso.client.create" : "sso.client.update", "application", id, "SUCCESS");
        var result = detail(id);
        if (secret != null)
            result.put("clientSecret", secret);
        return result;
    }

    @Transactional
    public Object rotate(UserPrincipal actor, String id) {
        if (!detail(id).get("client_type").equals("CONFIDENTIAL"))
            throw new ApiException(400, "SSO_CLIENT_INVALID");
        String secret = rotateSecret(id);
        repository.database().audit(actor.accountId(), "sso.client.rotate", "application", id, "SUCCESS");
        return Map.of("clientSecret", secret);
    }

    private String rotateSecret(String id) {
        var db = repository.database();
        db.jdbc.update("UPDATE client_credential SET status='REVOKED',revoked_at=? WHERE application_id=?",
                Database.now(), id);
        String secret = SsoService.opaque();
        db.insert("client_credential", Map.of("application_id", id, "credential_type", "CLIENT_SECRET", "secret_hash",
                passwords.encode(secret), "status", "ACTIVE", "created_at", Database.now()));
        return secret;
    }

    @Transactional
    public void disable(UserPrincipal actor, String id) {
        detail(id);
        repository.database().jdbc.update("UPDATE application SET status='DISABLED',updated_at=? WHERE id=?",
                Database.now(), id);
        repository.database().jdbc.update(
                "UPDATE client_credential SET status='REVOKED',revoked_at=? WHERE application_id=?", Database.now(),
                id);
        revoke(id);
        repository.database().audit(actor.accountId(), "sso.client.disable", "application", id, "SUCCESS");
    }

    private void revoke(String id) {
        repository.database().jdbc.update(
                "UPDATE refresh_token SET status='REVOKED',revoked_at=? WHERE application_id=?", Database.now(), id);
        repository.database().jdbc.update("UPDATE session_client SET logged_out_at=? WHERE application_id=?",
                Database.now(), id);
        repository.database().jdbc.update(
                "UPDATE authorization_code SET consumed_at=? WHERE application_id=? AND consumed_at IS NULL",
                Database.now(), id);
        repository.database().jdbc.update(
                "UPDATE user_consent SET status='REVOKED',revoked_at=? WHERE application_id=?", Database.now(), id);
    }

    static List<String> validateUris(List<String> values, boolean required) {
        if (values == null)
            values = List.of();
        if (values.size() > 10 || required && values.isEmpty() || new HashSet<>(values).size() != values.size())
            throw new ApiException(400, "INVALID_REDIRECT_URI");
        for (String value : values) {
            try {
                URI uri = URI.create(value);
                if (value.length() > 2048 || value.contains("*") || uri.getUserInfo() != null
                        || uri.getFragment() != null || uri.getHost() == null || uri.getPort() > 65535
                        || !("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())
                                && Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost())))
                    throw new IllegalArgumentException();
            } catch (RuntimeException e) {
                throw new ApiException(400, "INVALID_REDIRECT_URI");
            }
        }
        return List.copyOf(values);
    }

    private static List<String> strings(Object values) {
        return ((Collection<?>) values).stream().map(Object::toString).toList();
    }
}
