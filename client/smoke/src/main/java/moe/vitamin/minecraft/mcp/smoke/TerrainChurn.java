package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.util.List;

final class TerrainChurn implements SmokeRun.Stage {

    interface Settle {
        void run() throws IOException;
    }

    static final int CYCLES = 10;

    private static final int AWAY_TICKS = 2;
    private static final String BEHIND_THE_WALL = "fill -16 144 5 15 191 15 ";

    private final Transport transport;
    private final String player;
    private final Settle settle;

    TerrainChurn(Transport transport, String player, Settle settle) {
        this.transport = transport;
        this.player = player;
        this.settle = settle;
    }

    @Override
    public void beforeCaptures() throws IOException {
        for (int cycle = 0; cycle < CYCLES; cycle++) {
            transport.run(List.of("tp " + player + " 1000.0 198.38 0.0 0 0"));
            transport.awaitTicks(AWAY_TICKS);
            transport.run(List.of(
                    "tp " + player + " 0.0 198.38 0.0 0 0",
                    BEHIND_THE_WALL + "minecraft:stone",
                    BEHIND_THE_WALL + "minecraft:air",
                    BEHIND_THE_WALL + "minecraft:stone",
                    BEHIND_THE_WALL + "minecraft:air"));
        }
        transport.awaitPlayerAt(player, 0.0, 198.38, 0.0);
        settle.run();
    }
}
