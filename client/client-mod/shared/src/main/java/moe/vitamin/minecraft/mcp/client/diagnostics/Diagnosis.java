package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import moe.vitamin.minecraft.mcp.client.access.Stay;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import moe.vitamin.minecraft.mcp.client.capture.Sighting;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Problem;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;

public final class Diagnosis {

    private static final int LONGEST_TEXT = 2_000;
    private static final int MOST_TRACE_LINES = 20;
    private static final int MOST_REASON_LINES = 20;

    private final Problems problems = new Problems();
    private final ServerPacks packs = new ServerPacks();
    private final Set<Object> missingFonts = ConcurrentHashMap.newKeySet();
    private final Supplier<Stay> here;
    private final PrivateFolders folders;
    private final GameLog log;

    private volatile Stay reloadedOn = Stay.LOCAL;

    public Diagnosis(String instanceId, Supplier<Stay> here, PrivateFolders folders) {
        this.log = new GameLog(instanceId);
        this.here = here;
        this.folders = folders;
    }

    public ServerPacks packs() {
        return packs;
    }

    public void frameStarted() {
        log.settle();
    }

    public void reloadStarted(boolean withServerPacks) {
        Stay now = here.get();
        reloadedOn = withServerPacks ? new Stay(now.number(), now.visit(), false) : Stay.LOCAL;
        problems.clear();
    }

    public void reloadFailed(Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        Stay on = reloadedOn;
        problems.failed(text(cause.toString()), on);
        problems.add(Problem.RELOAD_FAILED, cause.getClass().getName(), text(cause.getMessage()), on);
    }

    public void itemModelMissing(Object id) {
        problems.addOnce(Problem.MISSING_MODEL, text(id.toString()), "an item asks for it with item_model", here.get());
    }

    public void fontFound(Object id) {
        if (!missingFonts.isEmpty()) {
            missingFonts.remove(id);
        }
    }

    public void fontMissing(Object id) {
        missingFonts.add(id);
        problems.addOnce(Problem.MISSING_FONT, text(id.toString()), null, here.get());
    }

    public void glyphMissing(Object font, int character) {
        if (!missingFonts.contains(font)) {
            problems.addOnce(Problem.MISSING_GLYPH, text(font + String.format(" U+%04X", character)), null, here.get());
        }
    }

    void logged(
            long epochMillis, String level, String logger, String format, Object[] arguments,
            Supplier<String> message, Throwable thrown) {
        Stay reload = reloadedOn;
        LoggedProblems.find(format, arguments, thrown, (kind, subject, detail) ->
                problems.add(kind, text(subject), text(detail), reload));
        Stay now = here.get();
        if (now.allowed() || now.undecided()) {
            log.add(now, epochMillis, level.toLowerCase(Locale.ROOT), logger, text(message.get()),
                    thrown == null ? null : trace(thrown));
        }
    }

    public ClientDiagnostics read(Sighting now, Object connection, DiagnosticsQuery query, String disconnect) {
        Problems.Listing found = problems.visible();
        return new ClientDiagnostics(
                now.place().phase().wire(),
                now.place().visitNumber(),
                now.synced(),
                now.syncSkipped(),
                new ClientDiagnostics.Reload(now.state().reloading(), found.failure()),
                packs.on(connection),
                found.problems(),
                found.dropped(),
                disconnect == null ? null : reason(disconnect),
                log.read(query));
    }

    private String text(String text) {
        return text == null ? null : PlainText.cut(clean(text), LONGEST_TEXT);
    }

    private String clean(String text) {
        return WebAddresses.clean(folders.clean(packs.clean(text)));
    }

    private String reason(String shown) {
        return shown.lines()
                .limit(MOST_REASON_LINES)
                .map(line -> PlainText.line(clean(PlainText.visible(line))))
                .collect(Collectors.joining("\n"));
    }

    private String trace(Throwable thrown) {
        StringWriter written = new StringWriter();
        thrown.printStackTrace(new PrintWriter(written));
        return clean(written.toString()).lines()
                .limit(MOST_TRACE_LINES)
                .map(line -> PlainText.cut(line, LONGEST_TEXT))
                .collect(Collectors.joining("\n"));
    }
}
