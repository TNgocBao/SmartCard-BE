package vn.kma.idp.sso;

import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Repository;
import vn.kma.idp.auth.repository.AuthRepository;
import vn.kma.idp.shared.Database;

@Repository
public class SsoRepository {
    private final Database db;
    private final AuthRepository sessions;

    public SsoRepository(Database db, AuthRepository sessions) {
        this.db = db;
        this.sessions = sessions;
    }

    public Database database() {
        return db;
    }

    Map<String, Object> client(String clientId) {
        var rows = db.jdbc.queryForList(
                "SELECT * FROM application WHERE client_id=? AND protocol='OIDC' AND status='ACTIVE'", clientId);
        if (rows.size() != 1)
            throw new SsoException("invalid_client", 401);
        return rows.getFirst();
    }

    Map<String, Object> sessionByCookie(String cookie) {
        if (cookie == null || !cookie.matches("[A-Za-z0-9_-]{43,128}"))
            return null;
        var rows = db.jdbc.queryForList("SELECT * FROM idp_session WHERE session_id_hash=? FOR UPDATE", SsoService.hash(cookie));
        return rows.size() == 1 && active(rows.getFirst()) ? rows.getFirst() : null;
    }

    Map<String, Object> session(String id) {
        var rows = db.jdbc.queryForList("SELECT * FROM idp_session WHERE id=?", id);
        if (rows.size() != 1 || !active(rows.getFirst()))
            throw new SsoException("invalid_grant");
        return rows.getFirst();
    }

    private boolean active(Map<String, Object> session) {
        return sessions.isSessionActive(session.get("id").toString(), session.get("account_id").toString());
    }

    Set<String> scopes(String app) {
        return new LinkedHashSet<>(db.jdbc.queryForList(
                "SELECT s.scope_name FROM application_scope a JOIN oidc_scope s ON s.id=a.scope_id WHERE a.application_id=? AND a.status='ACTIVE' AND s.is_active=true",
                String.class, app));
    }

    void storeScopes(String table, String ownerColumn, String owner, Set<String> scopes) {
        for (String scope : scopes) {
            var row = new HashMap<String, Object>();
            row.put(ownerColumn, owner);
            row.put("scope_id",
                    db.one("SELECT id FROM oidc_scope WHERE scope_name=? AND is_active=true", scope).get("id"));
            if (table.equals("user_consent_scope"))
                row.put("granted_at", Database.now());
            db.insert(table, row);
        }
    }

    Set<String> loadScopes(String table, String ownerColumn, String id) {
        return new LinkedHashSet<>(db.jdbc.queryForList("SELECT s.scope_name FROM " + table
                + " t JOIN oidc_scope s ON s.id=t.scope_id WHERE t." + ownerColumn + "=? ORDER BY s.scope_name",
                String.class, id));
    }

    void join(String sid, String app) {
        var rows = db.jdbc.queryForList("SELECT id FROM session_client WHERE session_id=? AND application_id=?", sid,
                app);
        if (rows.isEmpty())
            db.insert("session_client", Map.of("session_id", sid, "application_id", app, "joined_at", Database.now()));
        else
            db.jdbc.update(
                    "UPDATE session_client SET id=?,joined_at=?,logged_out_at=NULL WHERE id=? AND logged_out_at IS NOT NULL",
                    Database.id(), Database.now(), rows.getFirst().get("id"));
    }

    boolean joined(String sid, String app) {
        return db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM session_client WHERE session_id=? AND application_id=? AND logged_out_at IS NULL",
                Integer.class, sid, app) == 1;
    }

    String link(String sid, String app) {
        var rows = db.jdbc.queryForList(
                "SELECT id FROM session_client WHERE session_id=? AND application_id=? AND logged_out_at IS NULL", sid,
                app);
        if (rows.size() != 1)
            throw new SsoException("invalid_grant");
        return rows.getFirst().get("id").toString();
    }

    void grantConsent(Map<String, Object> session, String app, Set<String> scopes) {
        String account = session.get("account_id").toString();
        var rows = db.jdbc.queryForList("SELECT id,status FROM user_consent WHERE account_id=? AND application_id=?",
                account, app);
        String id;
        if (rows.isEmpty())
            id = db.insert("user_consent", Map.of("account_id", account, "application_id", app, "status", "ACTIVE",
                    "granted_at", Database.now()));
        else {
            id = rows.getFirst().get("id").toString();
            if (!"ACTIVE".equals(rows.getFirst().get("status")))
                db.jdbc.update("DELETE FROM user_consent_scope WHERE user_consent_id=?", id);
            db.jdbc.update("UPDATE user_consent SET status='ACTIVE',revoked_at=NULL,granted_at=? WHERE id=?",
                    Database.now(), id);
        }
        var existing = loadScopes("user_consent_scope", "user_consent_id", id);
        var added = new LinkedHashSet<>(scopes);
        added.removeAll(existing);
        storeScopes("user_consent_scope", "user_consent_id", id, added);
    }

    Map<String, Object> profile(String account, Set<String> scopes) {
        var row = db.one(
                "SELECT a.id,a.username,p.display_name,p.email,p.phone FROM account a JOIN identity i ON i.id=a.identity_id JOIN person p ON p.id=i.person_id WHERE a.id=?",
                account);
        var claims = new LinkedHashMap<String, Object>();
        claims.put("sub", account);
        if (scopes.contains("profile")) {
            claims.put("name", row.get("display_name"));
            claims.put("preferred_username", row.get("username"));
        }
        if (scopes.contains("email") && row.get("email") != null)
            claims.put("email", row.get("email"));
        if (scopes.contains("phone") && row.get("phone") != null)
            claims.put("phone_number", row.get("phone"));
        return claims;
    }

    void revokeApplicationSession(String sid, String app) {
        db.jdbc.update("UPDATE session_client SET logged_out_at=? WHERE session_id=? AND application_id=?",
                Database.now(), sid, app);
        db.jdbc.update("UPDATE refresh_token SET status='REVOKED',revoked_at=? WHERE session_id=? AND application_id=?",
                Database.now(), sid, app);
    }

    static boolean expired(Object value) {
        return value == null || !Instant.parse(value.toString()).isAfter(Instant.now());
    }
}
