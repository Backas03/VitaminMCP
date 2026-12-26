package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.lang.ref.WeakReference;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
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
    static final int LONGEST_START = 200;

    private static final int LONGEST_PROTOCOL = "https".length();
    private static final Pattern WEB = Pattern.compile("https?://", Pattern.CASE_INSENSITIVE);

    private record Pack(String address, boolean required, PackStatus status) {
    }

    private record Spaced(String start, boolean goesOn, String address) {
    }

    private final Map<UUID, Pack> packs = new Newest<>(MOST_PACKS);
    private final Map<String, Spaced> spaced = new Newest<>(MOST_PACKS);

    private volatile List<Spaced> sorted = List.of();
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
        if (WEB.matcher(logged).lookingAt() && logged.chars().anyMatch(Character::isWhitespace)) {
            remember(logged, address.trim());
        }
    }

    private void remember(String logged, String address) {
        boolean goesOn = logged.length() >= LONGEST_START;
        String compared = goesOn ? logged.substring(0, LONGEST_START) : logged;
        int protocol = compared.indexOf(':');
        String start = compared.substring(0, protocol).toLowerCase(Locale.ROOT) + compared.substring(protocol);
        spaced.remove(start);
        spaced.put(start, new Spaced(start, goesOn, address));
        sorted = spaced.values().stream().sorted(Comparator.comparing(Spaced::start)).toList();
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
        List<Spaced> known = sorted;
        if (known.isEmpty()) {
            return text;
        }
        StringBuilder cleaned = new StringBuilder();
        int done = 0;
        Matcher web = WEB.matcher(text);
        while (web.find()) {
            Spaced found = web.start() < done ? null : longestAt(known, text, web.start());
            if (found != null) {
                cleaned.append(text, done, web.start()).append(found.address);
                done = found.goesOn ? text.length() : web.start() + found.start.length();
            }
        }
        return cleaned.append(text, done, text.length()).toString();
    }

    private static Spaced longestAt(List<Spaced> sorted, String text, int from) {
        Spaced longest = null;
        int low = 0;
        int high = sorted.size();
        for (int i = 0; low < high; i++) {
            if (sorted.get(low).start.length() == i) {
                longest = sorted.get(low++);
            }
            if (from + i == text.length()) {
                break;
            }
            char next = i < LONGEST_PROTOCOL ? Character.toLowerCase(text.charAt(from + i)) : text.charAt(from + i);
            while (low < high && sorted.get(low).start.charAt(i) < next) {
                low++;
            }
            while (low < high && sorted.get(high - 1).start.charAt(i) > next) {
                high--;
            }
        }
        return longest;
    }

    private boolean sentBy(Object connection) {
        return connection != null && from.get() == connection;
    }
}
