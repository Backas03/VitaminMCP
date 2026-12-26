package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.lang.ref.WeakReference;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.PackStatus;

public final class ServerPacks {

    static final int MOST_PACKS = 64;
    static final int LONGEST_ADDRESS = 2_000;

    private record Pack(String address, boolean required, PackStatus status) {
    }

    private record Spaced(Pattern logged, String address) {
    }

    private final Map<UUID, Pack> packs = new Newest<>(MOST_PACKS);
    private final Map<String, Spaced> spaced = new Newest<>(MOST_PACKS);

    private volatile List<Spaced> longestFirst = List.of();
    private WeakReference<Object> from = new WeakReference<>(null);

    public synchronized void pushed(Object connection, UUID id, String url, boolean required) {
        if (!sentBy(connection)) {
            packs.clear();
            from = new WeakReference<>(connection);
        }
        String address = PlainText.cut(WebAddresses.bare(url), LONGEST_ADDRESS);
        packs.remove(id);
        packs.put(id, new Pack(address, required, PackStatus.WAITING));
        String logged = url.trim();
        if (logged.chars().anyMatch(Character::isWhitespace)) {
            remember(logged, address.trim());
        }
    }

    private void remember(String logged, String address) {
        String start = PlainText.cut(logged, LONGEST_ADDRESS);
        String pattern = Pattern.quote(start) + (start.length() < logged.length() ? ".*" : "");
        spaced.remove(start);
        spaced.put(start, new Spaced(
                Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL), address));
        longestFirst = spaced.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, Spaced> each) -> each.getKey().length()).reversed())
                .map(Map.Entry::getValue)
                .toList();
    }

    public synchronized void reported(Object connection, UUID id, PackStatus status) {
        if (sentBy(connection)) {
            packs.computeIfPresent(id, (same, pack) -> new Pack(pack.address, pack.required, status));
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
                        pack.getValue().address,
                        pack.getValue().required,
                        pack.getValue().status.wire()))
                .toList();
    }

    String clean(String text) {
        String cleaned = text;
        for (Spaced each : longestFirst) {
            cleaned = each.logged.matcher(cleaned).replaceAll(Matcher.quoteReplacement(each.address));
        }
        return cleaned;
    }

    private boolean sentBy(Object connection) {
        return connection != null && from.get() == connection;
    }
}
