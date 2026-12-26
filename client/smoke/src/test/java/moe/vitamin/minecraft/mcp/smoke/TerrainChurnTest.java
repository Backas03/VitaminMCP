package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class TerrainChurnTest {

    private final FakeTransport transport = new FakeTransport();

    private void churn() throws IOException {
        new TerrainChurn(transport, "MarkerClient", () -> transport.log.add("settle")).beforeCaptures();
    }

    @Test
    void takesThePlayerAwayAndBackEveryCycle() throws IOException {
        churn();
        assertEquals(TerrainChurn.CYCLES,
                transport.log.stream().filter(line -> line.startsWith("tp MarkerClient 1000.0 ")).count());
        assertEquals(TerrainChurn.CYCLES,
                transport.log.stream().filter(line -> line.startsWith("tp MarkerClient 0.0 198.38 0.0")).count());
    }

    @Test
    void leavesAirWhereItChangedBlocks() throws IOException {
        churn();
        List<String> fills = transport.log.stream().filter(line -> line.startsWith("fill ")).toList();
        assertTrue(fills.getLast().endsWith(" minecraft:air"), fills.getLast());
    }

    @Test
    void waitsForTheViewOnlyOnceThePlayerIsBack() throws IOException {
        churn();
        assertEquals(List.of("await position", "settle"),
                transport.log.subList(transport.log.size() - 2, transport.log.size()));
    }
}
