package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TerrainTest {

    private final Terrain terrain = new Terrain();

    @Test
    void aBufferInUseMeansASectionIsStillBeingBuilt() {
        assertTrue(terrain.everyBufferIsFree(false, 8));
        assertFalse(terrain.everyBufferIsFree(true, 0));
        assertFalse(terrain.everyBufferIsFree(true, 7));
        assertTrue(terrain.everyBufferIsFree(true, 8));
    }

    @Test
    void aBufferTheGameLostWithTheLastWorldIsNotWaitedFor() {
        assertTrue(terrain.everyBufferIsFree(false, 8));
        assertTrue(terrain.everyBufferIsFree(true, 8));
        assertTrue(terrain.everyBufferIsFree(false, 7));
        assertFalse(terrain.everyBufferIsFree(true, 6));
        assertTrue(terrain.everyBufferIsFree(true, 7));
    }
}
