package vn.kma.agent;

import java.util.*;
import java.util.function.Supplier;

/**
 * Slots remain stable while returned cards receive fresh cryptographic
 * identities.
 */
public final class VirtualCardInventory implements CardInventory {
    private static final class Entry {
        final String slot = UUID.randomUUID().toString();
        CardClient client;
        String id;
        String state = "FREE";

        Entry(CardClient client) throws CardOperationException {
            this.client = client;
            id = client.readIdentity().cardIdentifier();
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Set<String> identifiers = new HashSet<>();
    private final Supplier<CardClient> factory;

    public VirtualCardInventory(CardClient initial, Supplier<CardClient> factory) throws CardOperationException {
        this.factory = factory;
        add(initial);
    }

    synchronized void restore(CardClient client) throws CardOperationException {
        add(client);
    }

    private void add(CardClient client) throws CardOperationException {
        var entry = new Entry(client);
        if (!identifiers.add(entry.id))
            throw new CardOperationException("DUPLICATE_CARD_ID", 409, "Card ID bị trùng.");
        entries.add(entry);
    }

    public synchronized void synchronize(Map<String, String> view) throws CardOperationException {
        boolean admin = "true".equals(view.get("inventoryRead"));
        for (var entry : entries) {
            String state = view.get("state_" + entry.id);
            if (state == null)
                continue;
            entry.state = state;
        }
        if (admin && "true".equals(view.get("cardManage")) && entries.stream().noneMatch(e -> e.state.equals("FREE")))
            add(factory.get());
    }

    public synchronized List<Map<String, Object>> list(Map<String, String> view) {
        boolean admin = "true".equals(view.get("inventoryRead"));
        List<Map<String, Object>> result = new ArrayList<>();
        for (var entry : entries) {
            if (!admin && !owned(view, entry.id))
                continue;
            result.add(Map.of("slotId", entry.slot, "cardIdentifier", entry.id, "status", entry.state, "accountId",
                    view.getOrDefault("owner_" + entry.id, "")));
        }
        return result;
    }

    private static boolean owned(Map<String, String> view, String id) {
        return "ASSIGNED".equals(view.get("state_" + id))
                && Objects.equals(view.get("accountId"), view.get("owner_" + id));
    }

    public synchronized CardClient resolve(Map<String, String> view, String id, boolean management)
            throws CardOperationException {
        boolean admin = "true".equals(view.get("inventoryRead"));
        if (management && !"true".equals(view.get("cardManage")))
            throw denied();
        for (var entry : entries) {
            if (id != null && !id.isBlank() && !id.equals(entry.id))
                continue;
            if (!admin && !owned(view, entry.id))
                continue;
            if ((id == null || id.isBlank()) && admin && !entry.state.equals("FREE"))
                continue;
            return entry.client;
        }
        throw denied();
    }

    /**
     * Login can sign only a server challenge and never returns identity/profile
     * without a session.
     */
    public synchronized CardClient loginCard(String id) throws CardOperationException {
        for (var entry : entries)
            if (selector(entry.id).equals(id))
                return entry.client;
        throw new CardOperationException("CARD_NOT_AVAILABLE", 404, "Thẻ đã cấp không có trong Agent này.");
    }

    public static String selector(String id) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(id.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public synchronized void refreshed(CardClient client) throws CardOperationException {
        String id = client.readIdentity().cardIdentifier();
        for (var entry : entries)
            if (entry.client == client && !entry.id.equals(id)) {
                if (!identifiers.add(id))
                    throw new CardOperationException("DUPLICATE_CARD_ID", 409, "Card ID bị trùng.");
                entry.id = id;
                entry.state = "FREE";
            }
    }

    private static CardOperationException denied() {
        return new CardOperationException("CARD_ACCESS_DENIED", 403, "Bạn chưa được cấp thẻ này.");
    }
}
