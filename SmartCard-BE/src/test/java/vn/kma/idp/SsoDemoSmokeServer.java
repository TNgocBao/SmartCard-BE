package vn.kma.idp;

import java.util.*;
import org.springframework.boot.SpringApplication;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import vn.kma.idp.security.UserPrincipal;
import vn.kma.idp.shared.Database;
import vn.kma.idp.sso.SsoClientService;

/**
 * Disposable loopback browser fixture. Never used by production startup or
 * JUnit.
 */
public final class SsoDemoSmokeServer {
    public static void main(String[] args) {
        var context = SpringApplication.run(IdpApplication.class, "--spring.profiles.active=test",
                "--server.port=18081", "--server.address=127.0.0.1",
                "--spring.datasource.url=jdbc:h2:mem:sso_browser;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "--app.issuer=http://localhost:8788", "--app.sso.cookie-secure=false", "--app.mfa.require-admin=false",
                "--app.outbox.enabled=false");
        var db = context.getBean(Database.class);
        String person = db.insert("person",
                Map.of("display_name", "Người dùng thử SSO", "email", "demo@example.invalid", "status", "ACTIVE"));
        String identity = db.insert("identity",
                Map.of("person_id", person, "subject_id", Database.id(), "identity_type", "STAFF", "status", "ACTIVE"));
        String account = db.insert("account", Map.of("identity_id", identity, "username", "demo.sso", "status",
                "ACTIVE", "is_locked", false, "failed_login_attempts", 0));
        db.insert("credential", Map.of("account_id", account, "credential_type", "PASSWORD", "status", "ACTIVE",
                "secret_hash", context.getBean(BCryptPasswordEncoder.class).encode("Demo-only-password-2026")));
        String admin = db.one("SELECT id FROM account WHERE username='admin'").get("id").toString();
        for (int port : List.of(3001, 3002)) {
            context.getBean(SsoClientService.class).save(new UserPrincipal(admin, "fixture", List.of()), null,
                    new SsoClientService.Input(port == 3001 ? "sso-demo" : "sso-demo-2",
                            port == 3001 ? "Cổng dịch vụ KMA" : "Cổng dịch vụ KMA 2", "PUBLIC",
                            List.of("http://localhost:" + port + "/auth/callback"),
                            List.of("http://localhost:" + port + "/auth/logged-out"),
                            List.of("openid", "profile", "email", "offline_access"), true, "ACTIVE"));
        }
        System.out.println("SSO BROWSER FIXTURE READY: isolated H2, loopback 18081");
    }
}
