package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import moe.vitamin.minecraft.mcp.client.access.Stay;
import moe.vitamin.minecraft.mcp.client.access.Visit;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Problem;

final class Problems {

    static final int MOST_KEPT = 2_000;

    record Listing(List<Problem> problems, long dropped, String failure) {
    }

    private record Key(String kind, String subject, Visit visit, boolean local) {
    }

    private record Found(Stay on, Problem problem) {
    }

    private final Map<Key, Found> found = new LinkedHashMap<>();

    private long dropped;
    private String failure;
    private Stay failedOn;

    synchronized void clear() {
        found.clear();
        dropped = 0;
        failure = null;
        failedOn = null;
    }

    synchronized void failed(String reason, Stay on) {
        failure = reason;
        failedOn = on;
    }

    synchronized void add(String kind, String subject, String detail, Stay on) {
        Key key = key(kind, subject, on);
        Found before = found.get(key);
        if (before != null) {
            found.put(key, new Found(on, more(before.problem, 1)));
        } else if (found.size() < MOST_KEPT) {
            found.put(key, new Found(on, new Problem(kind, subject, detail, 1)));
        } else if (on.visible()) {
            dropped++;
        }
    }

    synchronized void addOnce(String kind, String subject, String detail, Stay on) {
        if (!found.containsKey(key(kind, subject, on))) {
            add(kind, subject, detail, on);
        }
    }

    synchronized Listing visible() {
        Map<Key, Problem> merged = new LinkedHashMap<>();
        for (Found each : found.values()) {
            if (each.on.visible()) {
                merged.merge(new Key(each.problem.kind(), each.problem.subject(), null, true), each.problem,
                        (first, again) -> more(first, again.count()));
            }
        }
        List<Problem> problems = merged.values().stream().limit(ClientDiagnostics.MOST_PROBLEMS).toList();
        return new Listing(problems, dropped + merged.size() - problems.size(),
                failedOn != null && failedOn.visible() ? failure : null);
    }

    private static Key key(String kind, String subject, Stay on) {
        return new Key(kind, subject, on.visit(), on.local());
    }

    private static Problem more(Problem problem, long times) {
        return new Problem(problem.kind(), problem.subject(), problem.detail(), problem.count() + times);
    }
}
