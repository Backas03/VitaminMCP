package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import moe.vitamin.minecraft.mcp.client.access.Stay;
import moe.vitamin.minecraft.mcp.client.access.Visit;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Problem;

final class Problems {

    static final int MOST_KEPT = 2_000;

    enum Source { RELOAD, MODELS, FONTS }

    record Listing(List<Problem> problems, long dropped, String failure) {
    }

    private record Key(Source source, String kind, String subject, Visit visit, boolean local)
            implements Comparable<Key> {
        @Override
        public int compareTo(Key other) {
            return subject.compareTo(other.subject);
        }
    }

    private record Same(String kind, String subject) {
    }

    private record Found(Stay on, Problem problem) {
    }

    private final Map<Key, Found> found = new LinkedHashMap<>();
    private final Map<Source, Long> dropped = new EnumMap<>(Source.class);

    private String failure;
    private Stay failedOn;
    private Stay roomMadeOn;

    synchronized void clear() {
        found.clear();
        dropped.clear();
        failure = null;
        failedOn = null;
        roomMadeOn = null;
    }

    synchronized void clear(Source source) {
        found.keySet().removeIf(key -> key.source == source);
        dropped.remove(source);
    }

    synchronized void failed(String reason, Stay on) {
        failure = reason;
        failedOn = on;
    }

    synchronized void add(Source source, String kind, String subject, String detail, Stay on) {
        Key key = key(source, kind, subject, on);
        Found before = found.get(key);
        if (before == null && found.size() == MOST_KEPT && on.visible() && !on.equals(roomMadeOn)) {
            found.values().removeIf(each -> !each.on.visible());
            roomMadeOn = on;
        }
        if (before != null) {
            found.put(key, new Found(on, more(before.problem, 1)));
        } else if (found.size() < MOST_KEPT) {
            found.put(key, new Found(on, new Problem(kind, subject, detail, 1)));
        } else {
            passedOver(source, 1, on);
        }
    }

    synchronized void passedOver(Source source, long problems, Stay on) {
        if (problems > 0 && on.visible()) {
            dropped.merge(source, problems, Long::sum);
        }
    }

    synchronized void addOnce(Source source, String kind, String subject, String detail, Stay on) {
        if (!found.containsKey(key(source, kind, subject, on))) {
            add(source, kind, subject, detail, on);
        }
    }

    synchronized Listing visible() {
        Map<Same, Problem> merged = new LinkedHashMap<>();
        for (Found each : found.values()) {
            if (each.on.visible()) {
                merged.merge(new Same(each.problem.kind(), each.problem.subject()), each.problem,
                        (first, again) -> more(first, again.count()));
            }
        }
        List<Problem> problems = merged.values().stream().limit(ClientDiagnostics.MOST_PROBLEMS).toList();
        long uncounted = dropped.values().stream().mapToLong(Long::longValue).sum();
        return new Listing(problems, uncounted + merged.size() - problems.size(),
                failedOn != null && failedOn.visible() ? failure : null);
    }

    private static Key key(Source source, String kind, String subject, Stay on) {
        return new Key(source, kind, subject, on.visit(), on.local());
    }

    private static Problem more(Problem problem, long times) {
        return new Problem(problem.kind(), problem.subject(), problem.detail(), problem.count() + times);
    }
}
