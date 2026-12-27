package vn.kma.idp;

import java.security.Permission;

/**
 * Offline verification hook. Java 25 removed the Security Manager API, so
 * isolation is enforced by test fixtures.
 */
@SuppressWarnings("removal")
public final class NetworkIsolation {
    private NetworkIsolation() {
    }

    public static synchronized void install() {
        if (Runtime.version().feature() >= 25)
            return;
        SecurityManager previous = System.getSecurityManager();
        if (previous instanceof OfflineOnly)
            return;
        System.setSecurityManager(new OfflineOnly(previous));
    }

    /**
     * The live verification JVM may connect only to the published local MySQL port.
     */
    public static synchronized void installMySqlOnly() {
        if (Runtime.version().feature() >= 25)
            return;
        SecurityManager previous = System.getSecurityManager();
        if (previous instanceof MySqlOnly)
            return;
        System.setSecurityManager(new MySqlOnly(previous));
    }

    private static final class MySqlOnly extends SecurityManager {
        private final SecurityManager previous;

        MySqlOnly(SecurityManager previous) {
            this.previous = previous;
        }

        @Override
        public void checkPermission(Permission permission) {
            if (previous != null)
                previous.checkPermission(permission);
        }

        @Override
        public void checkPermission(Permission permission, Object context) {
            if (previous != null)
                previous.checkPermission(permission, context);
        }

        @Override
        public void checkConnect(String host, int port) {
            if (!"127.0.0.1".equals(host) || (port != 13306 && port != -1))
                throw new SecurityException("Only loopback MySQL is permitted in live database verification");
        }

        @Override
        public void checkConnect(String host, int port, Object context) {
            checkConnect(host, port);
        }

        @Override
        public void checkListen(int port) {
            throw new SecurityException("Listening prohibited in database verification");
        }

        @Override
        public void checkAccept(String host, int port) {
            throw new SecurityException("Accept prohibited in database verification");
        }
    }

    private static final class OfflineOnly extends SecurityManager {
        private final SecurityManager previous;

        OfflineOnly(SecurityManager previous) {
            this.previous = previous;
        }

        @Override
        public void checkPermission(Permission permission) {
            if (previous != null)
                previous.checkPermission(permission);
        }

        @Override
        public void checkPermission(Permission permission, Object context) {
            if (previous != null)
                previous.checkPermission(permission, context);
        }

        @Override
        public void checkConnect(String host, int port) {
            throw new SecurityException("Network prohibited in offline verification");
        }

        @Override
        public void checkConnect(String host, int port, Object context) {
            throw new SecurityException("Network prohibited in offline verification");
        }

        @Override
        public void checkListen(int port) {
            throw new SecurityException("Listening prohibited in offline verification");
        }

        @Override
        public void checkAccept(String host, int port) {
            throw new SecurityException("Network prohibited in offline verification");
        }
    }
}
