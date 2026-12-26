package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.PackStatus;

public final class ServerPacks {

    private static final int LONGEST_ADDRESS = 2_000;

    private record Pack(String url, boolean required, PackStatus status) {
    }

    private final Map<UUID, Pack> packs = new LinkedHashMap<>();
    private final CopyOnWriteArrayList<String> addressesWithSpaces = new CopyOnWriteArrayList<>();

    private WeakReference<Object> from = new WeakReference<>(null);

    public synchronized void pushed(Object connection, UUID id, String url, boolean required) {
        if (!sentBy(connection)) {
            packs.clear();
            addressesWithSpaces.clear();
            from = new WeakReference<>(connection);
        }
        if (url.chars().anyMatch(Character::isWhitespace)) {
            addressesWithSpaces.addIfAbsent(url);
        }
        packs.remove(id);
        packs.put(id, new Pack(url, required, PackStatus.WAITING));
    }

    public synchronized void reported(Object connection, UUID id, PackStatus status) {
        if (sentBy(connection)) {
            packs.computeIfPresent(id, (same, pack) -> new Pack(pack.url, pack.required, status));
        }
    }

    public synchronized void popped(Object connection, UUID id) {
        if (sentBy(connection)) {
            packs.remove(id);
        }
    }

    public synchronized void poppedAll(Object connection) {
        if (sentBy(connection)) {
            packs.clear();
        }
    }

    public synchronized List<PackStatus> statuses(Object connection) {
        return sentBy(connection) ? packs.values().stream().map(Pack::status).toList() : List.of();
    }

    synchronized List<ClientDiagnostics.Pack> on(Object connection) {
        if (!sentBy(connection)) {
            return List.of();
        }
        return packs.entrySet().stream()
                .map(pack -> new ClientDiagnostics.Pack(
                        pack.getKey().toString(),
                        PlainText.cut(WebAddresses.bare(pack.getValue().url), LONGEST_ADDRESS),
                        pack.getValue().required,
                        pack.getValue().status.wire()))
                .toList();
    }

    String clean(String text) {
        String cleaned = text;
        for (String address : addressesWithSpaces) {
            cleaned = cleaned.replace(address, WebAddresses.bare(address));
        }
        return WebAddresses.clean(cleaned);
    }

    private boolean sentBy(Object connection) {
        return connection != null && from.get() == connection;
    }
}
