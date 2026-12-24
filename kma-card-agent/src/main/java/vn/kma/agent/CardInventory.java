package vn.kma.agent;

import java.util.List;
import java.util.Map;

/** Shared access rules for software cards and one-at-a-time Oracle cards. */
interface CardInventory extends AutoCloseable {
    void synchronize(Map<String, String> view) throws CardOperationException;

    List<Map<String, Object>> list(Map<String, String> view) throws CardOperationException;

    CardClient resolve(Map<String, String> view, String id, boolean management) throws CardOperationException;

    CardClient loginCard(String selector) throws CardOperationException;

    default void beginReset(CardClient client) throws CardOperationException {
    }

    void refreshed(CardClient client) throws CardOperationException;

    @Override
    default void close() throws Exception {
    }
}
