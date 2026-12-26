package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.access.Stay;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Log;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.LogLine;
import moe.vitamin.minecraft.mcp.contract.client.ClientLogCursor;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;

final class GameLog {

    static final int MOST_LINES = 2_000;
    static final int MOST_HELD = 500;
    static final int MOST_LETTERS = 4_000_000;

    private record Heard(Stay on, LogLine line) {
        private int letters() {
            return line.message().length() + (line.thrown() == null ? 0 : line.thrown().length());
        }
    }

    private static final class Kept {
        private final Deque<Heard> heard = new ArrayDeque<>();
        private final int most;
        private int letters;

        private Kept(int most) {
            this.most = most;
        }

        private void add(Heard line) {
            heard.addLast(line);
            letters += line.letters();
            while (heard.size() > most || letters > MOST_LETTERS) {
                letters -= heard.removeFirst().letters();
            }
        }

        private void clear() {
            heard.clear();
            letters = 0;
        }
    }

    private final Kept lines = new Kept(MOST_LINES);
    private final Kept held = new Kept(MOST_HELD);
    private final String instanceId;

    private long next;

    GameLog(String instanceId) {
        this.instanceId = instanceId;
    }

    synchronized void add(
            Stay on, long epochMillis, String level, String logger, String message, String thrown) {
        settle();
        Heard heard = new Heard(on, new LogLine(0, epochMillis, on.number(), level, logger, message, thrown));
        if (on.undecided()) {
            if (!held.heard.isEmpty() && held.heard.getFirst().on.visit() != on.visit()) {
                held.clear();
            }
            held.add(heard);
        } else if (on.allowed()) {
            keep(heard);
        }
    }

    synchronized void settle() {
        if (held.heard.isEmpty() || held.heard.getFirst().on.undecided()) {
            return;
        }
        if (held.heard.getFirst().on.allowed()) {
            held.heard.forEach(this::keep);
        }
        held.clear();
    }

    private void keep(Heard heard) {
        LogLine line = heard.line;
        lines.add(new Heard(heard.on, new LogLine(next++, line.epochMillis(), line.visit(), line.level(),
                line.logger(), line.message(), line.thrown())));
    }

    synchronized Log read(DiagnosticsQuery query) {
        settle();
        long first = query.cursor() == null ? 0 : query.cursor().next();
        if (first > next) {
            throw Refusal.badRequest("This cursor is ahead of the log. Use nextCursor from an earlier answer.");
        }
        long oldest = lines.heard.isEmpty() ? next : lines.heard.getFirst().line.sequence();
        long dropped = query.cursor() == null ? 0 : Math.max(0, oldest - first);
        List<LogLine> items = new ArrayList<>();
        boolean started = query.since() == null;
        for (Heard heard : lines.heard) {
            started = started || heard.line.epochMillis() >= query.since();
            if (!started || heard.line.sequence() < first || !heard.on.allowed()) {
                continue;
            }
            if (items.size() == query.limit()) {
                return new Log(items, cursor(items.getLast().sequence() + 1), true, dropped);
            }
            items.add(heard.line);
        }
        return new Log(items, cursor(next), false, dropped);
    }

    private String cursor(long from) {
        return new ClientLogCursor(instanceId, from).toString();
    }
}
