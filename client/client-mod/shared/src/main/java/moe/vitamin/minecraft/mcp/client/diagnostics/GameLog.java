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

    private record Heard(Stay on, LogLine line) {
    }

    private final Deque<Heard> lines = new ArrayDeque<>();
    private final String instanceId;

    private long next;

    GameLog(String instanceId) {
        this.instanceId = instanceId;
    }

    synchronized void add(
            Stay on, long epochMillis, String level, String logger, String message, String thrown) {
        if (lines.size() == MOST_LINES) {
            lines.removeFirst();
        }
        lines.addLast(new Heard(
                on, new LogLine(next++, epochMillis, on.number(), level, logger, message, thrown)));
    }

    synchronized Log read(DiagnosticsQuery query) {
        long first = query.cursor() == null ? 0 : query.cursor().next();
        if (first > next) {
            throw Refusal.badRequest("This cursor is ahead of the log. Use nextCursor from an earlier answer.");
        }
        long oldest = lines.isEmpty() ? next : lines.getFirst().line.sequence();
        long dropped = query.cursor() == null ? 0 : Math.max(0, oldest - first);
        List<LogLine> items = new ArrayList<>();
        boolean started = query.since() == null;
        for (Heard heard : lines) {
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
