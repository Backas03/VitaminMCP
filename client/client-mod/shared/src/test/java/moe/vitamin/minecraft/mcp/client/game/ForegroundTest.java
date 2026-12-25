package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.Platform;

class ForegroundTest {

    @Test
    void asksWindowsAndOnlyWindowsWhichWindowIsInFront() {
        assertEquals(Platform.get() == Platform.WINDOWS, Foreground.asksTheSystem());
    }
}
