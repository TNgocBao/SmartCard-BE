package vn.kma.idp;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Uses the published Docker MySQL port, without needing access to the Docker
 * API.
 */
public final class MySqlVerificationLauncher {
    public static void main(String[] args) throws Exception {
        NetworkIsolation.installMySqlOnly();
        String rootPassword = System.getenv("VERIFY_MYSQL_ROOT_PASSWORD");
        if (rootPassword == null || rootPassword.isBlank())
            throw new IllegalArgumentException("Set VERIFY_MYSQL_ROOT_PASSWORD; never pass it as a command argument");
        String prefix = "kma_verify_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String password = UUID.randomUUID().toString() + UUID.randomUUID();
        Path output = Path.of("target/mysql-live");
        Files.createDirectories(output);
        var report = new LinkedHashMap<String, Object>();
        report.put("recordedAt", Instant.now().toString());
        report.put("transport", "JDBC to Docker-published MySQL 127.0.0.1:13306; MockMvc with actual Spring Security");
        report.put("testPrefix", prefix);
        var results = new ArrayList<Map<String, Object>>();
        report.put("suites", results);
        var properties = new Properties();
        properties.setProperty("user", "root");
        properties.setProperty("password", rootPassword);
        DriverManager.setLoginTimeout(8);
        try (var connection = DriverManager.getConnection(
                "jdbc:mysql://127.0.0.1:13306/?serverTimezone=UTC&connectTimeout=8000&socketTimeout=15000", properties);
                var sql = connection.createStatement()) {
            try (var version = sql.executeQuery("SELECT VERSION(), @@hostname")) {
                version.next();
                report.put("mysqlVersion", version.getString(1));
                report.put("mysqlHostname", version.getString(2));
                System.out.println("LIVE MYSQL CONNECTED: " + version.getString(1));
            }
            if (args.length == 2 && args[0].equals("--cleanup")) {
                String previous = args[1];
                if (!previous.matches("kma_verify_[a-f0-9]{12}"))
                    throw new IllegalArgumentException("Invalid test cleanup prefix");
                for (String suite : List.of("business", "sso"))
                    sql.execute("DROP DATABASE IF EXISTS `" + previous + "_" + suite + "`");
                sql.execute("DROP USER IF EXISTS '" + previous + "'@'%'");
                System.out.println("Removed interrupted verification databases and test-only user: " + previous);
                return;
            }
            if (args.length != 0)
                throw new IllegalArgumentException("Unknown verification arguments");
            boolean userCreated = false;
            var created = new ArrayList<String>();
            try {
                sql.execute("CREATE USER '" + prefix + "'@'%' IDENTIFIED BY '" + password + "'");
                userCreated = true;
                for (String suite : List.of("business", "sso")) {
                    String schema = prefix + "_" + suite;
                    sql.execute("CREATE DATABASE `" + schema + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
                    created.add(schema);
                    sql.execute("GRANT ALL PRIVILEGES ON `" + schema + "`.* TO '" + prefix + "'@'%'");
                }
                for (String suite : List.of("business", "sso")) {
                    String main = suite.equals("business") ? "IntegrationChecks" : "SsoFlowChecks";
                    var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                            "-Djava.security.manager=allow", "-XX:+DisableAttachMechanism", "-cp",
                            System.getProperty("java.class.path"), "vn.kma.idp." + main);
                    process.environment()
                            .putAll(Map.of("VERIFY_MYSQL_ENABLED", "isolated-docker", "VERIFY_MYSQL_HOST", "127.0.0.1",
                                    "VERIFY_MYSQL_PREFIX", prefix, "VERIFY_MYSQL_USER", prefix, "VERIFY_MYSQL_PASSWORD",
                                    password, "OTEL_SDK_DISABLED", "true"));
                    process.environment().remove("VERIFY_MYSQL_ROOT_PASSWORD");
                    Path log = output.resolve(suite + ".log");
                    process.redirectErrorStream(true).redirectOutput(log.toFile());
                    var child = process.start();
                    boolean finished = child.waitFor(300, TimeUnit.SECONDS);
                    if (!finished) {
                        child.destroyForcibly().waitFor();
                    }
                    int exit = finished ? child.exitValue() : -1;
                    results.add(Map.of("suite", suite, "passed", exit == 0, "exitCode", exit, "log", log.toString(),
                            "timedOut", !finished));
                    System.out.println("LIVE MYSQL " + suite + ": " + (exit == 0 ? "PASS" : "FAIL; see " + log));
                    new ObjectMapper().writerWithDefaultPrettyPrinter()
                            .writeValue(output.resolve("results.json").toFile(), report);
                }
            } finally {
                for (String schema : created) {
                    if (!schema.startsWith(prefix + "_") || !schema.matches("kma_verify_[a-f0-9]{12}_(business|sso)"))
                        throw new IllegalStateException("Unexpected cleanup target");
                    sql.execute("DROP DATABASE `" + schema + "`");
                }
                if (userCreated)
                    sql.execute("DROP USER '" + prefix + "'@'%'");
                report.put("testDatabasesAndUserRemoved", true);
                new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.resolve("results.json").toFile(),
                        report);
            }
        }
        if (results.size() != 2 || results.stream().anyMatch(row -> !Boolean.TRUE.equals(row.get("passed"))))
            throw new AssertionError("Live MySQL checks failed; see target/mysql-live");
        System.out.println("LIVE MYSQL VERIFICATION PASSED; application data unchanged");
    }
}
