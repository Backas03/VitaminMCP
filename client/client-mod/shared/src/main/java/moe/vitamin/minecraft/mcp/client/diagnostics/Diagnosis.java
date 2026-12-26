package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.BitSet;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import moe.vitamin.minecraft.mcp.client.access.Stay;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import moe.vitamin.minecraft.mcp.client.capture.Sighting;
import moe.vitamin.minecraft.mcp.client.diagnostics.Problems.Source;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Problem;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;

public final class Diagnosis {

    static final int MOST_FONTS = 64;
    static final int LONGEST_RAW = 40_000;

    private static final int LONGEST_TEXT = 2_000;
    private static final int LONGEST_LINE = 500;
    private static final int MOST_TRACE_LINES = 20;
    private static final int MOST_REASON_LINES = 20;
    private static final int NO_CHARACTER = -1;
    private static final int MOST_OTHERS = 1 << 20;

    private record Sight(String kind, Object id, int character) {
    }

    private record Drawn(Set<Sight> kept, BitSet others) {
        Drawn() {
            this(new HashSet<>(), new BitSet());
        }
    }

    private final Problems problems = new Problems();
    private final ServerPacks packs = new ServerPacks();
    private final Set<Object> missingFonts =
            Collections.synchronizedSet(Collections.newSetFromMap(new Newest<>(MOST_FONTS)));
    private final Map<Source, Drawn> drawn = new EnumMap<>(Source.class);
    private final Supplier<Stay> here;
    private final PrivateFolders folders;
    private final GameLog log;

    private volatile Stay reloadedOn = Stay.LOCAL;
    private Stay drawnOn = Stay.LOCAL;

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

    public void reloadStarted(boolean withPacksOfThisPlace) {
        Stay now = here.get();
        reloadedOn = withPacksOfThisPlace ? new Stay(now.number(), now.visit(), false) : Stay.LOCAL;
        problems.clear();
        synchronized (drawn) {
            drawn.clear();
        }
    }

    public void modelsReplaced() {
        forget(Source.MODELS);
    }

    public void fontsReplaced() {
        missingFonts.clear();
        forget(Source.FONTS);
    }

    private void forget(Source source) {
        problems.clear(source);
        synchronized (drawn) {
            drawn.remove(source);
        }
    }

    public void reloadFailed(Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        Stay on = reloadedOn;
        problems.failed(text(cause.toString()), on);
        problems.add(Source.RELOAD, Problem.RELOAD_FAILED, cause.getClass().getName(), text(cause.getMessage()), on);
    }

    public void itemModelMissing(Object id) {
        drawn(Source.MODELS, Problem.MISSING_MODEL, id, NO_CHARACTER, "an item asks for it with item_model");
    }

    public void fontMissing(Object id) {
        missingFonts.remove(id);
        missingFonts.add(id);
        drawn(Source.FONTS, Problem.MISSING_FONT, id, NO_CHARACTER, null);
    }

    public void glyphMissing(Object font, int character) {
        if (!missingFonts.contains(font)) {
            drawn(Source.FONTS, Problem.MISSING_GLYPH, font, character, null);
        }
    }

    private void drawn(Source source, String kind, Object id, int character, String detail) {
        Stay now = here.get();
        Sight sight = new Sight(kind, id, character);
        synchronized (drawn) {
            if (now.visit() != drawnOn.visit() || now.local() != drawnOn.local()) {
                drawn.clear();
                drawnOn = now;
            }
            Drawn before = drawn.computeIfAbsent(source, unused -> new Drawn());
            if (before.kept.contains(sight)) {
                return;
            }
            if (before.kept.size() == Problems.MOST_KEPT) {
                countOnce(source, sight, before.others, now);
                return;
            }
            before.kept.add(sight);
        }
        String subject = character == NO_CHARACTER ? id.toString() : id + String.format(" U+%04X", character);
        problems.addOnce(source, kind, text(subject), detail, now);
    }

    private void countOnce(Source source, Sight sight, BitSet counted, Stay on) {
        int place = sight.hashCode() & (MOST_OTHERS - 1);
        if (on.visible() && !counted.get(place)) {
            counted.set(place);
            problems.drop(source);
        }
    }

    void logged(
            long epochMillis, String level, String logger, String format, Object[] arguments,
            Supplier<String> message, Throwable thrown) {
        Stay reload = reloadedOn;
        LoggedProblems.find(format, arguments, thrown, (kind, subject, detail) ->
                problems.add(Source.RELOAD, kind, text(subject), text(detail), reload));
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

    public String inOneLine(String text) {
        String line = text.lines().collect(Collectors.joining(" "));
        return PlainText.cut(clean(PlainText.visible(line)), LONGEST_LINE);
    }

    private String text(String text) {
        return text == null ? null : PlainText.cut(clean(text), LONGEST_TEXT);
    }

    private String clean(String text) {
        String start = PlainText.cut(text, LONGEST_RAW);
        String cleaned = folders.clean(packs.clean(start));
        return WebAddresses.clean(
                start.length() == text.length() ? cleaned : WebAddresses.withoutTheCutEnd(cleaned));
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
