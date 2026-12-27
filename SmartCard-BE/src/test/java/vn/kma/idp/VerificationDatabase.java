package vn.kma.idp;

import java.util.Map;
import org.springframework.core.env.MapPropertySource;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;

/** Opt-in database used only by the disposable Docker verification project. */
final class VerificationDatabase {
    private VerificationDatabase() {
    }

    static boolean mysql() {
        String mode = System.getenv("VERIFY_MYSQL_ENABLED");
        if (mode == null)
            return false;
        if (!mode.equals("isolated-docker"))
            throw new IllegalArgumentException("VERIFY_MYSQL_ENABLED must be isolated-docker");
        return true;
    }

    static void configure(AnnotationConfigWebApplicationContext context, String suite) {
        if (!mysql())
            return;
        if (!suite.equals("sso") && !suite.equals("business"))
            throw new IllegalArgumentException("Unknown verification suite");
        String password = System.getenv("VERIFY_MYSQL_PASSWORD");
        if (password == null || password.isBlank())
            throw new IllegalArgumentException("Missing isolated MySQL test password");
        String host = System.getenv().getOrDefault("VERIFY_MYSQL_HOST", "database");
        String prefix = System.getenv().getOrDefault("VERIFY_MYSQL_PREFIX", "kma_verify");
        String user = System.getenv().getOrDefault("VERIFY_MYSQL_USER", "kma_verify");
        if (!host.equals("database") && !host.equals("127.0.0.1"))
            throw new IllegalArgumentException("Verification requires Docker DNS or the published loopback port");
        if (!prefix.matches("kma_verify(?:_[a-f0-9]{12})?") || !user.equals(prefix))
            throw new IllegalArgumentException("Verification schemas and user must be isolated");
        String port = host.equals("database") ? "3306" : "13306";
        context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("isolated-docker-mysql",
                        Map.of("spring.datasource.url",
                                "jdbc:mysql://" + host + ":" + port + "/" + prefix + "_" + suite
                                        + "?useUnicode=true&characterEncoding=UTF-8&serverTimezone=UTC",
                                "spring.datasource.username", user, "spring.datasource.password", password)));
    }

    static String label() {
        return mysql() ? "MySQL 8.4 / isolated Docker verification databases" : "H2 in memory";
    }

    static String tableCountSql() {
        return "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema="
                + (mysql() ? "DATABASE()" : "'public'")
                + " AND table_type='BASE TABLE' AND table_name<>'flyway_schema_history'";
    }
}
