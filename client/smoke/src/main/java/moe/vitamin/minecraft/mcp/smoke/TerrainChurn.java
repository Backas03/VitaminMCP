package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

final class TerrainChurn implements SmokeRun.Stage {

    interface Settle {
        void run() throws IOException;
    }

    static final int CYCLES = 6;
    static final int TICKS_PER_CYCLE = 30;
    static final int WEST = -48;
    static final int EAST = 47;
    static final int NEAR = 16;
    static final int FAR = 63;
    static final List<Integer> SECTION_FLOORS = List.of(160, 176, 192, 208);
    static final int FILLED_LEVELS = 4;
    static final List<String> HEAVY = List.of("minecraft:glass_pane", "minecraft:iron_bars");
    static final Duration READY_WITHIN = Duration.ofSeconds(180);
    static final Duration CYCLES_WITHIN = Duration.ofSeconds(120);
    static final int FRAMES_TO_JUDGE = 60;
    static final int FRAMES_AT_MOST = 120;
    static final Duration STUCK_AFTER = Duration.ofSeconds(30);

    private static final int CHUNK = 16;
    private static final int CHANGED_LEVEL = 8;
    private static final int CATCH_UP_TICKS = 2;
    private static final int READY_FRAMES = 3;

    private final Transport transport;
    private final ClientControl client;
    private final Map<String, Object> report;
    private final Duration readyWithin;
    private final Settle settle;
    private final LongSupplier nanoTime;

    TerrainChurn(Transport transport, ClientControl client, Map<String, Object> report, Duration readyWithin,
            Settle settle) {
        this(transport, client, report, readyWithin, settle, System::nanoTime);
    }

    TerrainChurn(Transport transport, ClientControl client, Map<String, Object> report, Duration readyWithin,
            Settle settle, LongSupplier nanoTime) {
        this.transport = transport;
        this.client = client;
        this.report = report;
        this.readyWithin = readyWithin;
        this.settle = settle;
        this.nanoTime = nanoTime;
    }

    @Override
    public void beforeCaptures() throws IOException {
        List<Object> cycles = new ArrayList<>();
        report.put("terrainChurn", cycles);
        report.put("terrainChurnCyclesSkipped", 0);
        Throwable failure = null;
        try {
            transport.together(filled(false));
            awaitReady("after the blocks were placed", record("terrainChurnFilled"));
            long cyclesStarted = nanoTime.getAsLong();
            for (int cycle = 1; cycle <= CYCLES; cycle++) {
                if (cycle > 1 && nanoTime.getAsLong() - cyclesStarted >= CYCLES_WITHIN.toNanos()) {
                    report.put("terrainChurnCyclesSkipped", CYCLES - cycles.size());
                    break;
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                cycles.add(entry);
                churn(entry);
                awaitReady("after cycle " + cycle, entry);
            }
        } catch (Throwable thrown) {
            failure = thrown;
            throw thrown;
        } finally {
            cleanUp(failure);
        }
        awaitReady("after the blocks were cleared", record("terrainChurnCleared"));
        settle.run();
    }

    private Map<String, Object> record(String key) {
        Map<String, Object> entry = new LinkedHashMap<>();
        report.put(key, entry);
        return entry;
    }

    private void cleanUp(Throwable failure) {
        RuntimeException first = null;
        for (List<String> commands : List.of(filled(true), changed("minecraft:air"))) {
            try {
                transport.together(commands);
            } catch (RuntimeException e) {
                if (failure != null) {
                    failure.addSuppressed(e);
                } else if (first == null) {
                    first = e;
                } else {
                    first.addSuppressed(e);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }

    private void churn(Map<String, Object> entry) {
        long started = System.nanoTime();
        long firstFrame = number(client.state().get("frame"));
        long lastFrame = firstFrame;
        int busy = 0;
        for (int tick = 0; tick < TICKS_PER_CYCLE; tick++) {
            transport.together(changed(tick % 2 == 0 ? HEAVY.getFirst() : "minecraft:air"));
            Map<String, Object> state = client.state();
            lastFrame = number(state.get("frame"));
            if (!Boolean.TRUE.equals(state.get("terrainReady"))) {
                busy++;
            }
        }
        entry.put("changeMillis", Duration.ofNanos(System.nanoTime() - started).toMillis());
        entry.put("changes", TICKS_PER_CYCLE);
        entry.put("framesDuringChanges", lastFrame - firstFrame);
        entry.put("changesSeenNotReady", busy);
    }

    private void awaitReady(String when, Map<String, Object> entry) {
        transport.awaitTicks(CATCH_UP_TICKS);
        long started = System.nanoTime();
        long waitingSince = nanoTime.getAsLong();
        Frames frames = new Frames();
        try {
            Await.until("the terrain", readyWithin, () -> {
                Map<String, Object> state = client.state();
                boolean ready = Boolean.TRUE.equals(state.get("terrainReady"));
                frames.see(number(state.get("frame")), ready);
                if (!ready && frames.drawn() > FRAMES_AT_MOST
                        && nanoTime.getAsLong() - waitingSince >= STUCK_AFTER.toNanos()) {
                    throw new SmokeException(frames.verdict(when));
                }
                return frames.readyInARow >= READY_FRAMES ? true : null;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(frames.verdict(when) + ": " + e.getMessage());
        } finally {
            entry.put("millisWaited", Duration.ofNanos(System.nanoTime() - started).toMillis());
            entry.put("framesWaited", frames.drawn());
            entry.put("framesNotReady", frames.notReady);
        }
    }

    private static final class Frames {

        private long first = -1;
        private long last = -1;
        private int readyInARow;
        private int notReady;

        void see(long frame, boolean ready) {
            if (first < 0) {
                first = frame;
            }
            if (!ready) {
                readyInARow = 0;
                if (frame > last) {
                    notReady++;
                }
            } else if (frame > last) {
                readyInARow++;
            }
            last = frame;
        }

        long drawn() {
            return last - first;
        }

        String verdict(String when) {
            String seen = " (" + notReady + " seen not ready)";
            return drawn() < FRAMES_TO_JUDGE
                    ? "the client draws too slowly to judge the terrain " + when + ": only " + drawn()
                            + " frames" + seen
                    : "the terrain verdict never finishes " + when + ": " + drawn() + " frames drawn" + seen;
        }
    }

    private static List<String> filled(boolean clear) {
        List<String> commands = new ArrayList<>();
        for (int i = 0; i < SECTION_FLOORS.size(); i++) {
            int floor = SECTION_FLOORS.get(i);
            commands.add("fill " + WEST + " " + floor + " " + NEAR + " " + EAST + " " + (floor + FILLED_LEVELS - 1)
                    + " " + FAR + " " + (clear ? "minecraft:air" : HEAVY.get(i % HEAVY.size())));
        }
        return commands;
    }

    private static List<String> changed(String block) {
        List<String> commands = new ArrayList<>();
        for (int floor : SECTION_FLOORS) {
            for (int z = NEAR + CHUNK / 2; z <= FAR; z += CHUNK) {
                int y = floor + CHANGED_LEVEL;
                commands.add("fill " + WEST + " " + y + " " + z + " " + EAST + " " + y + " " + z + " " + block);
            }
        }
        return commands;
    }

    private static long number(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw new SmokeException("the harness state has no frame: " + value);
    }
}
