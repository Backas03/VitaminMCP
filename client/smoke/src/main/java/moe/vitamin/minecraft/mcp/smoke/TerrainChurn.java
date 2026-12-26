package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    static final Duration READY_WITHIN = Duration.ofSeconds(10);

    private static final int CHUNK = 16;
    private static final int CHANGED_LEVEL = 8;
    private static final int CATCH_UP_TICKS = 2;
    private static final int READY_FRAMES = 3;

    private final Transport transport;
    private final ClientControl client;
    private final Map<String, Object> report;
    private final Duration readyWithin;
    private final Settle settle;

    TerrainChurn(Transport transport, ClientControl client, Map<String, Object> report, Duration readyWithin,
            Settle settle) {
        this.transport = transport;
        this.client = client;
        this.report = report;
        this.readyWithin = readyWithin;
        this.settle = settle;
    }

    @Override
    public void beforeCaptures() throws IOException {
        List<Object> cycles = new ArrayList<>();
        report.put("terrainChurn", cycles);
        try {
            transport.together(filled(false));
            report.put("terrainChurnMillisUntilFilled", awaitReady("after the blocks were placed"));
            for (int cycle = 1; cycle <= CYCLES; cycle++) {
                Map<String, Object> entry = new LinkedHashMap<>();
                cycles.add(entry);
                churn(entry);
                entry.put("millisUntilReady", awaitReady("after cycle " + cycle));
            }
        } finally {
            transport.together(filled(true));
            transport.together(changed("minecraft:air"));
        }
        awaitReady("after the blocks were cleared");
        settle.run();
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

    private long awaitReady(String when) {
        transport.awaitTicks(CATCH_UP_TICKS);
        long started = System.nanoTime();
        long[] seen = {-1, 0};
        try {
            Await.until("the terrain", readyWithin, () -> {
                Map<String, Object> state = client.state();
                long frame = number(state.get("frame"));
                if (!Boolean.TRUE.equals(state.get("terrainReady"))) {
                    seen[1] = 0;
                } else if (frame > seen[0]) {
                    seen[1]++;
                }
                seen[0] = frame;
                return seen[1] >= READY_FRAMES ? true : null;
            });
        } catch (SmokeException e) {
            throw new SmokeException("the terrain verdict never finishes " + when + ": " + e.getMessage());
        }
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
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
