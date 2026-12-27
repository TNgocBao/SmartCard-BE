package vn.kma.agent;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;

/**
 * One live Oracle card, many independent persisted images. Switching is
 * serialized by the bridge.
 */
final class OracleCardInventory implements CardInventory {
    interface Runtime {
        void load(String slot, boolean fresh) throws CardOperationException;

        void save(String slot) throws CardOperationException;

        boolean imageExists(String slot) throws CardOperationException;
    }

    private static final class Entry {
        final String slot;
        String id;
        String state = "FREE";
        boolean requiresUpgrade;

        Entry(String slot, String id) {
            this.slot = slot;
            this.id = id;
        }
    }

    private final Path directory;
    private final CardClient client;
    private final Runtime runtime;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final FileChannel lockChannel;
    private final FileLock lock;
    private Entry active;
    private boolean failed;
    private String failureCode = "ORACLE_SWITCH_FAILED";
    private boolean closed;
    private String resetSlot;

    OracleCardInventory(AgentConfig config, CardClient client) throws CardOperationException {
        this(home(config).resolve("state"), client,
                new OracleSimulatorRuntime(home(config), config.getSimulatorPort()));
    }

    private static Path home(AgentConfig config) throws CardOperationException {
        if (!"127.0.0.1".equals(config.getSimulatorHost()) && !"localhost".equals(config.getSimulatorHost()))
            throw new CardOperationException("ORACLE_CONFIGURATION_INVALID", 500,
                    "Kho Oracle chỉ quản lý simulator loopback.");
        return Path.of(System.getProperty("kma.agent.directory", ".")).resolve("../oracle-simulator").normalize()
                .toAbsolutePath();
    }

    OracleCardInventory(Path directory, CardClient client, Runtime runtime) throws CardOperationException {
        this.directory = directory;
        this.client = client;
        this.runtime = runtime;
        FileChannel openedChannel = null;
        FileLock acquiredLock = null;
        try {
            PrivateStorage.createDirectory(directory);
            openedChannel = FileChannel.open(directory.resolve("inventory.lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE);
            acquiredLock = openedChannel.tryLock();
            if (acquiredLock == null)
                throw new IOException("Another Agent owns the Oracle inventory");
            Properties index = new Properties();
            Path file = directory.resolve("inventory.properties");
            if (Files.exists(file))
                try (var input = Files.newInputStream(file)) {
                    index.load(input);
                }
            var identifiers = new HashSet<String>();
            for (String slot : index.stringPropertyNames().stream().sorted().toList()) {
                if (!slot.matches("[a-zA-Z0-9_-]{1,64}") || !index.getProperty(slot).matches("[A-F0-9]{32}(:legacy)?"))
                    throw new IOException("Invalid inventory index");
                String value = index.getProperty(slot);
                if (!identifiers.add(value.substring(0, 32)))
                    throw new IOException("Duplicate inventory identity");
                Entry entry = new Entry(slot, value.substring(0, 32));
                entry.requiresUpgrade = value.endsWith(":legacy");
                entries.put(slot, entry);
            }
            Path journal = directory.resolve("reset.pending");
            if (Files.exists(journal)) {
                resetSlot = Files.readString(journal).trim();
                if (!entries.containsKey(resetSlot))
                    throw new IOException("Invalid reset journal");
            }
            if (entries.size() > 1000)
                throw new IOException("Oracle card inventory is too large");
            // Preserve the user's pre-existing default card; never replace its applet
            // automatically.
            Path legacy = directory.resolve("card-image.bin");
            if (entries.isEmpty() && Files.exists(legacy)) {
                Path imported = directory.resolve("card-default.bin");
                if (!Files.exists(imported))
                    Files.copy(legacy, imported);
                entries.put("default", new Entry("default", ""));
            }
        } catch (IOException | RuntimeException e) {
            try {
                if (acquiredLock != null)
                    acquiredLock.release();
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            try {
                if (openedChannel != null)
                    openedChannel.close();
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw new CardOperationException("ORACLE_STORAGE_FAILED", 503, "Không mở được kho thẻ Oracle.", e);
        }
        lockChannel = openedChannel;
        lock = acquiredLock;
    }

    @Override
    public synchronized void synchronize(Map<String, String> view) throws CardOperationException {
        requireHealthy();
        boolean manage = "true".equals(view.get("inventoryRead")) && "true".equals(view.get("cardManage"));
        if (manage && resetSlot != null) {
            Entry resetting = entries.get(resetSlot);
            activate(resetting, false);
            String actual = client.readIdentity().cardIdentifier();
            if (!actual.equals(resetting.id))
                refreshed(client);
        }
        for (Entry entry : entries.values()) {
            if (entry.id.isEmpty()) {
                if (!manage)
                    continue;
                activate(entry, false);
                refreshed(client);
            }
            if (view.containsKey("state_" + entry.id) || "true".equals(view.get("inventoryRead")))
                entry.state = view.getOrDefault("state_" + entry.id, "FREE");
            if ("FREE".equals(entry.state) && entry.requiresUpgrade)
                entry.state = "UPGRADE_REQUIRED";
        }
        if (manage && entries.values().stream().noneMatch(entry -> "FREE".equals(entry.state)))
            create();
    }

    private void create() throws CardOperationException {
        if (entries.size() >= 1000)
            throw new CardOperationException("ORACLE_INVENTORY_FULL", 409, "Kho Oracle đã đầy.");
        Entry entry = new Entry(UUID.randomUUID().toString(), "");
        activate(entry, true);
        entry.id = client.readIdentity().cardIdentifier();
        if (entries.values().stream().anyMatch(existing -> existing.id.equals(entry.id))) {
            failed = true;
            throw new CardOperationException("DUPLICATE_CARD_ID", 409, "Card ID bị trùng.");
        }
        // A new slot is published only after its image and index are committed.
        try {
            runtime.save(entry.slot);
            active = null;
            entries.put(entry.slot, entry);
            saveIndex();
        } catch (CardOperationException e) {
            entries.remove(entry.slot);
            failed = true;
            throw e;
        }
    }

    private void activate(Entry entry, boolean fresh) throws CardOperationException {
        requireHealthy();
        if (active == entry)
            return;
        try {
            if (active != null) {
                runtime.save(active.slot);
                active = null;
            }
            if (!fresh && !runtime.imageExists(entry.slot))
                throw new CardOperationException("ORACLE_STATE_MISSING", 409,
                        "Không tìm thấy file trạng thái thẻ. Chưa nạp thẻ trắng thay thế.");
            runtime.load(entry.slot, fresh);
            active = entry;
            String actual = client.readIdentity().cardIdentifier();
            entry.requiresUpgrade = !client.supportsSecureApplet();
            if (!entry.id.isEmpty() && !entry.id.equals(actual) && !entry.slot.equals(resetSlot))
                throw new CardOperationException("CARD_CHANGED", 409, "File trạng thái không khớp Card ID đã đăng ký.");
        } catch (CardOperationException e) {
            failureCode = e.getErrorCode();
            failed = true;
            throw e;
        }
    }

    @Override
    public synchronized List<Map<String, Object>> list(Map<String, String> view) throws CardOperationException {
        requireHealthy();
        boolean admin = "true".equals(view.get("inventoryRead"));
        var result = new ArrayList<Map<String, Object>>();
        for (Entry entry : entries.values()) {
            if (!admin && !owned(view, entry.id))
                continue;
            result.add(Map.of("slotId", entry.slot, "cardIdentifier", entry.id, "status", entry.state, "accountId",
                    view.getOrDefault("owner_" + entry.id, ""), "active", entry == active, "stateFile",
                    "card-" + entry.slot + ".bin"));
        }
        return result;
    }

    @Override
    public synchronized CardClient resolve(Map<String, String> view, String id, boolean management)
            throws CardOperationException {
        if (management && !"true".equals(view.get("cardManage")))
            throw denied();
        boolean admin = "true".equals(view.get("inventoryRead"));
        for (Entry entry : entries.values()) {
            if (id != null && !id.isBlank() && !id.equals(entry.id))
                continue;
            if (!admin && !owned(view, entry.id))
                continue;
            if ((id == null || id.isBlank()) && admin && !"FREE".equals(entry.state))
                continue;
            activate(entry, false);
            return client;
        }
        throw denied();
    }

    @Override
    public synchronized CardClient loginCard(String selector) throws CardOperationException {
        for (Entry entry : entries.values()) {
            if (VirtualCardInventory.selector(entry.id).equals(selector)) {
                activate(entry, false);
                return client;
            }
        }
        throw new CardOperationException("CARD_NOT_AVAILABLE", 404, "Thẻ đã cấp không có trong kho Oracle.");
    }

    @Override
    public synchronized void beginReset(CardClient selected) throws CardOperationException {
        requireHealthy();
        if (selected != client || active == null)
            throw denied();
        try {
            Path pending = Files.createTempFile(directory, "reset-", ".tmp");
            try {
                try (var output = FileChannel.open(pending, StandardOpenOption.WRITE)) {
                    output.write(ByteBuffer.wrap(active.slot.getBytes(StandardCharsets.UTF_8)));
                    output.force(true);
                }
                replace(pending, directory.resolve("reset.pending"));
            } finally {
                Files.deleteIfExists(pending);
            }
            resetSlot = active.slot;
        } catch (IOException e) {
            throw new CardOperationException("ORACLE_STORAGE_FAILED", 503, "Không ghi được trạng thái cấp lại thẻ.", e);
        }
    }

    @Override
    public synchronized void refreshed(CardClient changed) throws CardOperationException {
        if (active == null || changed != client)
            throw denied();
        requireHealthy();
        Entry changedEntry = active;
        try {
            String nextId = changed.readIdentity().cardIdentifier();
            if (entries.values().stream().anyMatch(entry -> entry != changedEntry && entry.id.equals(nextId)))
                throw new CardOperationException("DUPLICATE_CARD_ID", 409, "Card ID bị trùng.");
            boolean legacy = !changed.supportsSecureApplet();
            runtime.save(changedEntry.slot);
            active = null;
            changedEntry.id = nextId;
            changedEntry.requiresUpgrade = legacy;
            changedEntry.state = "FREE";
            saveIndex();
            if (changedEntry.slot.equals(resetSlot)) {
                Files.deleteIfExists(directory.resolve("reset.pending"));
                resetSlot = null;
            }
        } catch (CardOperationException e) {
            failed = true;
            throw e;
        } catch (IOException e) {
            failed = true;
            throw new CardOperationException("ORACLE_STORAGE_FAILED", 503, "Không hoàn tất được nhật ký cấp lại.", e);
        }
    }

    private void saveIndex() throws CardOperationException {
        Path temporary = null;
        try {
            Properties index = new Properties();
            for (Entry entry : entries.values())
                index.setProperty(entry.slot, entry.id + (entry.requiresUpgrade ? ":legacy" : ""));
            temporary = Files.createTempFile(directory, "inventory-", ".tmp");
            try (var output = Files.newOutputStream(temporary)) {
                index.store(output, "Oracle card slots; not user identities");
            }
            replace(temporary, directory.resolve("inventory.properties"));
        } catch (IOException e) {
            failed = true;
            throw new CardOperationException("ORACLE_STORAGE_FAILED", 503, "Không lưu được danh sách thẻ Oracle.", e);
        }
    }

    private static void replace(Path temporary, Path destination) throws IOException {
        try {
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean owned(Map<String, String> view, String id) {
        return "ASSIGNED".equals(view.get("state_" + id))
                && Objects.equals(view.get("accountId"), view.get("owner_" + id));
    }

    private void requireHealthy() throws CardOperationException {
        if (closed)
            throw new CardOperationException("ORACLE_INVENTORY_CLOSED", 503,
                    "Kho thẻ đã dừng. Hãy khởi động lại Agent.");
        if (failed)
            throw new CardOperationException(failureCode, 503,
                    "Kho Oracle đang dừng sau lỗi chuyển thẻ. Kiểm tra log trước khi khởi động lại Agent.");
    }

    private static CardOperationException denied() {
        return new CardOperationException("CARD_ACCESS_DENIED", 403, "Bạn chưa được cấp thẻ này.");
    }

    @Override
    public synchronized void close() throws Exception {
        if (closed)
            return;
        closed = true;
        try {
            if (active != null)
                runtime.save(active.slot);
        } finally {
            lock.release();
            lockChannel.close();
        }
    }
}
