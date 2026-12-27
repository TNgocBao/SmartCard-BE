package vn.kma.agent;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Owns only simulators started through runtime-control.ps1, always on the
 * configured port.
 */
final class OracleSimulatorRuntime implements OracleCardInventory.Runtime {
    private final Path home;
    private final int port;

    OracleSimulatorRuntime(Path home, int port) {
        this.home = home;
        this.port = port;
    }

    @Override
    public void load(String slot, boolean fresh) throws CardOperationException {
        run(List.of("-File", home.resolve("runtime-control.ps1").toString(), "-Action", "Start", "-CardName", slot,
                "-Port", Integer.toString(port)));
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (System.nanoTime() < deadline) {
                boolean ready = false;
                try (Socket connection = new Socket()) {
                    connection.connect(new InetSocketAddress("127.0.0.1", port), 300);
                    ready = true;
                } catch (IOException ignored) {
                }
                if (ready) {
                    if (fresh)
                        install();
                    return;
                }
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw failure(e);
                }
            }
            throw new CardOperationException("ORACLE_START_FAILED", 503,
                    "Oracle chưa mở cổng. Kiểm tra log trong oracle-simulator/state/managed.");
        } catch (CardOperationException e) {
            try {
                save(slot);
            } catch (CardOperationException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private void install() throws CardOperationException {
        Path installer = home.getParent().resolve("SmartCard-FE/card-applet/install-simulator.ps1");
        try {
            run(List.of("-File", installer.toString(), "-Port", Integer.toString(port)));
        } catch (CardOperationException e) {
            throw new CardOperationException("ORACLE_APPLET_INSTALL_FAILED", 503,
                    "Không cài được applet lên thẻ Oracle mới. Kiểm tra bản CAP và log trong state/managed.", e);
        }
    }

    @Override
    public void save(String slot) throws CardOperationException {
        run(List.of("-File", home.resolve("runtime-control.ps1").toString(), "-Action", "Stop", "-CardName", slot,
                "-Port", Integer.toString(port)));
    }

    @Override
    public boolean imageExists(String slot) throws CardOperationException {
        Path image = home.resolve("state/card-" + slot + ".bin");
        try {
            return Files.isRegularFile(image) && Files.size(image) > 0;
        } catch (IOException e) {
            throw new CardOperationException("ORACLE_STORAGE_FAILED", 503, "Không đọc được file trạng thái thẻ.", e);
        }
    }

    private void run(List<String> arguments) throws CardOperationException {
        try {
            Path logDirectory = home.resolve("state/managed");
            Files.createDirectories(logDirectory);
            Path log = Files.createTempFile(logDirectory, "control-", ".log");
            Path powershell = Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"),
                    "System32/WindowsPowerShell/v1.0/powershell.exe");
            var command = new ArrayList<String>();
            command.add(powershell.toString());
            command.add("-NoProfile");
            command.add("-NonInteractive");
            command.addAll(arguments);
            Process process = new ProcessBuilder(command).directory(home.toFile()).redirectErrorStream(true)
                    .redirectOutput(log.toFile()).start();
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                throw new CardOperationException("ORACLE_SWITCH_FAILED", 503,
                        "Chuyển thẻ quá thời gian; giữ nguyên file cũ. Kiểm tra log điều phối Oracle.");
            }
            if (process.exitValue() != 0)
                throw new CardOperationException("ORACLE_SWITCH_FAILED", 503,
                        "Không chuyển được thẻ. Kiểm tra " + log.getFileName() + " trong state/managed.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(e);
        } catch (IOException e) {
            throw failure(e);
        }
    }

    private static CardOperationException failure(Exception cause) {
        return new CardOperationException("ORACLE_SWITCH_FAILED", 503,
                "Điều phối Oracle bị gián đoạn; chưa công nhận chuyển thẻ.", cause);
    }
}
