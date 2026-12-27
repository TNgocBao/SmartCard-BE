package vn.kma.agent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * Exercises the real inventory coordinator with an injectable runtime, without
 * starting Oracle.
 */
public final class OracleInventoryChecks {
    private static final class Runtime implements OracleCardInventory.Runtime, CardTransport {
        final Map<String, byte[]> images = new HashMap<>();
        InMemorySimulatorTransport loaded;
        String activeSlot;
        boolean failSave;
        boolean failInstall;
        int saves;

        public void load(String slot, boolean fresh) throws CardOperationException {
            require(activeSlot == null, "previous card must be saved before another load");
            if (fresh && failInstall)
                throw new CardOperationException("ORACLE_APPLET_INSTALL_FAILED", 503, "Injected CAP install failure");
            loaded = new InMemorySimulatorTransport();
            if (!fresh) {
                try {
                    loaded.readState(new DataInputStream(new ByteArrayInputStream(images.get(slot))));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            activeSlot = slot;
        }

        public void save(String slot) throws CardOperationException {
            require(slot.equals(activeSlot), "save active slot only");
            if (failSave)
                throw new CardOperationException("ORACLE_SWITCH_FAILED", 503, "Simulated save failure");
            try {
                var bytes = new ByteArrayOutputStream();
                loaded.writeState(new DataOutputStream(bytes));
                images.put(slot, bytes.toByteArray());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            activeSlot = null;
            loaded = null;
            saves++;
        }

        public boolean imageExists(String slot) { return images.containsKey(slot); }

        public String transportType() {
            return "SIMULATOR";
        }

        public boolean isCardPresent() {
            return loaded != null;
        }

        public void connect() throws CardOperationException {
            if (loaded == null)
                throw new CardOperationException("CARD_NOT_AVAILABLE", 503, "No card");
            loaded.connect();
        }

        public void disconnect() {
            if (loaded != null)
                loaded.disconnect();
        }

        public byte[] transmit(byte[] apdu) throws CardOperationException {
            return loaded.transmit(apdu);
        }
    }

    public static void main(String[] args) throws Exception {
        var directory = Files.createTempDirectory("oracle-inventory-check-");
        var runtime = new Runtime();
        var client = new CardClient(runtime);
        var admin = new HashMap<String, String>();
        admin.put("inventoryRead", "true");
        admin.put("cardManage", "true");
        admin.put("accountId", "admin");
        String first;
        String firstSlot;
        try (var inventory = new OracleCardInventory(directory, client, runtime)) {
            inventory.synchronize(admin);
            require(inventory.list(admin).size() == 1, "initial free card");
            first = inventory.list(admin).getFirst().get("cardIdentifier").toString();
            firstSlot = inventory.list(admin).getFirst().get("slotId").toString();
            inventory.resolve(admin, first, true).provisionProfile("99999999".toCharArray(), "A", "User A", "", "2026");
            admin.put("state_" + first, "ASSIGNED");
            admin.put("owner_" + first, "A");
            inventory.synchronize(admin);
            require(inventory.list(admin).size() == 2, "one reserve when assigned");
            String second = inventory.list(admin).get(1).get("cardIdentifier").toString();
            inventory.resolve(admin, second, true).provisionProfile("99999999".toCharArray(), "B", "User B", "",
                    "2026");
            require("User A"
                    .equals(inventory.resolve(admin, first, false).readProfile("123456".toCharArray()).fullName()),
                    "switching A/B/A preserves independent profile");
            require("User B"
                    .equals(inventory.resolve(admin, second, false).readProfile("123456".toCharArray()).fullName()),
                    "B snapshot remains independent");
            var owner = Map.of("accountId", "A", "inventoryRead", "false", "state_" + first, "ASSIGNED",
                    "owner_" + first, "A");
            inventory.synchronize(owner);
            require(inventory.list(owner).size() == 1, "owner sees assigned card only");
            denied(() -> inventory.resolve(owner, second, false));
            admin.put("state_" + first, "RETURNED");
            inventory.synchronize(admin);
            require(inventory.list(admin).size() == 2, "returned card does not add a reserve when one exists");
            require("RETURNED".equals(inventory.list(admin).getFirst().get("status")),
                    "return waits for PUK-authenticated erase");
            inventory.resolve(admin, first, false);
            runtime.failSave = true;
            try {
                inventory.resolve(admin, second, false);
                throw new AssertionError("failed save allowed switch");
            } catch (CardOperationException expected) {
                require("ORACLE_SWITCH_FAILED".equals(expected.getErrorCode()), "failed switch status");
            } finally {
                runtime.failSave = false;
            }
        }
        try (var reopened = new OracleCardInventory(directory, client, runtime)) {
            reopened.synchronize(admin);
            require(reopened.list(admin).size() == 2, "inventory index survives restart");
            require("User A"
                    .equals(reopened.resolve(admin, first, false).readProfile("123456".toCharArray()).fullName()),
                    "saved A survives coordinator restart");
            reopened.beginReset(client);
            client.resetCard("99999999".toCharArray(), "123456".toCharArray(), "next-puk-2026-ok".toCharArray());
            // Simulate a lost HTTP response: save on shutdown without refreshing the ID in
            // the index.
        }
        try (var recovered = new OracleCardInventory(directory, client, runtime)) {
            recovered.synchronize(admin);
            var restoredSlot = recovered.list(admin).stream().filter(row -> firstSlot.equals(row.get("slotId")))
                    .findFirst().orElseThrow();
            String renewed = restoredSlot.get("cardIdentifier").toString();
            require("FREE".equals(restoredSlot.get("status")), "recovered card is not assigned yet");
            require(!first.equals(renewed), "reset journal reconciles a lost response across restart");
            require(!recovered.resolve(admin, renewed, true).readProfile("123456".toCharArray()).provisioned(),
                    "recovered issue remains blank and unassigned");
            require(!Files.exists(directory.resolve("reset.pending")),
                    "reset journal completed after snapshot and index commit");
        }
        var failedRuntime = new Runtime();
        failedRuntime.failInstall = true;
        var failedDirectory = Files.createTempDirectory("oracle-install-failure-");
        try (var inventory = new OracleCardInventory(failedDirectory, new CardClient(failedRuntime), failedRuntime)) {
            try {
                inventory.synchronize(admin);
                throw new AssertionError("failed installation was published");
            } catch (CardOperationException expected) {
                require("ORACLE_APPLET_INSTALL_FAILED".equals(expected.getErrorCode()), "installation error is precise");
            }
            try {
                inventory.list(admin);
                throw new AssertionError("failed inventory allowed reads");
            } catch (CardOperationException expected) {
                require("ORACLE_APPLET_INSTALL_FAILED".equals(expected.getErrorCode()), "latched error retains install cause");
            }
            require(!Files.exists(failedDirectory.resolve("inventory.properties")), "failed card is not indexed");
        }
        System.out.println("ORACLE INVENTORY COORDINATOR CHECKS PASSED (injected runtime; not Oracle execution)");
    }

    private static void require(boolean value, String message) {
        if (!value)
            throw new AssertionError(message);
    }

    private static void denied(Action action) throws Exception {
        try {
            action.run();
        } catch (CardOperationException e) {
            require(e.getHttpStatus() == 403, "access status");
            return;
        }
        throw new AssertionError("Unauthorized card access");
    }

    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }
}
