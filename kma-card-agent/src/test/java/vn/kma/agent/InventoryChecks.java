package vn.kma.agent;

import java.util.*;

public final class InventoryChecks {
    public static void main(String[] args) throws Exception {
        var initial = new CardClient(new InMemorySimulatorTransport());
        var inventory = new VirtualCardInventory(initial, () -> new CardClient(new InMemorySimulatorTransport()));
        String first = initial.readIdentity().cardIdentifier();
        var admin = new HashMap<String, String>();
        admin.put("inventoryRead", "true");
        admin.put("accountId", "admin");
        admin.put("cardManage", "true");
        require(inventory.list(admin).size() == 1, "initial pool");
        require(inventory.loginCard(VirtualCardInventory.selector(first)) == initial, "private login selector");
        admin.put("state_" + first, "ASSIGNED");
        admin.put("owner_" + first, "user0");
        inventory.synchronize(admin);
        require(inventory.list(admin).size() == 2, "reserve after assignment");
        for (int i = 0; i < 500; i++) {
            String user = "user" + i;
            var owner = new HashMap<String, String>();
            owner.put("accountId", user);
            owner.put("inventoryRead", "false");
            owner.put("state_" + first, "ASSIGNED");
            owner.put("owner_" + first, user);
            inventory.synchronize(owner);
            require(inventory.list(owner).size() == 1, "own card visible " + i);
            require(inventory.resolve(owner, first, false) == initial, "own card read " + i);
            var other = new HashMap<String, String>(owner);
            other.put("accountId", "other" + i);
            require(inventory.list(other).isEmpty(), "other user sees no cards " + i);
            denied(() -> inventory.resolve(other, first, false));
            denied(() -> inventory.resolve(owner, first, true));
            denied(() -> inventory.resolve(owner, "INVALID" + user, false));
            var empty = Map.of("accountId", user, "inventoryRead", "false");
            require(inventory.list(empty).isEmpty(), "unassigned sees no cards " + i);
            denied(() -> inventory.resolve(empty, null, false));
            require(inventory.list(admin).size() == 2, "pool growth without allocation " + i);
            var reader = new HashMap<String, String>(admin);
            reader.put("cardManage", "false");
            reader.put("accountId", "reader" + i);
            require(inventory.list(reader).size() == 2, "read permission sees inventory " + i);
            require(inventory.resolve(reader, first, false) == initial, "read permission reads selected card " + i);
            denied(() -> inventory.resolve(reader, first, true));
        }
        initial.provisionProfile("99999999".toCharArray(), "OLD", "Old User", "", "2026");
        admin.put("state_" + first, "RETURNED");
        inventory.synchronize(admin);
        var slots = inventory.list(admin);
        require(slots.size() == 2, "returned slot retained without adding card");
        require(slots.getFirst().get("status").equals("RETURNED"), "returned card waits for authenticated cleaning");
        require(slots.getFirst().get("cardIdentifier").equals(first), "return alone cannot rotate keys");
        String oldKey = initial.readIdentity().publicKeySpki();
        initial.resetCard("99999999".toCharArray(), "123456".toCharArray());
        inventory.refreshed(initial);
        String fresh = initial.readIdentity().cardIdentifier();
        require(!fresh.equals(first), "authenticated reset rotates identity");
        require(!initial.readProfile("123456".toCharArray()).provisioned(), "old profile removed");
        require(!initial.readIdentity().publicKeySpki().equals(oldKey), "old key removed");
        admin.put("state_" + fresh, "ASSIGNED");
        inventory.synchronize(admin);
        require(inventory.list(admin).size() == 2, "free reserve reused");
        String second = slots.get(1).get("cardIdentifier").toString();
        admin.put("state_" + second, "ASSIGNED");
        inventory.synchronize(admin);
        require(inventory.list(admin).size() == 3, "new card only when all used");
        var ids = new HashSet<String>();
        for (var row : inventory.list(admin))
            require(ids.add(row.get("cardIdentifier").toString()), "unique ID");
        System.out.println("INVENTORY CHECKS PASSED: 500 access matrices plus pool lifecycle");
    }

    private static void denied(Action action) throws Exception {
        try {
            action.run();
        } catch (CardOperationException e) {
            require(e.getHttpStatus() == 403, "permission status");
            return;
        }
        throw new AssertionError("access granted");
    }

    private static void require(boolean condition, String message) {
        if (!condition)
            throw new AssertionError(message);
    }

    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }
}
