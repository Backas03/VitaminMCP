package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.ToggleKeyMapping;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ToggleKeysTest {

    private final ToggleKeys toggles = new ToggleKeys();
    private boolean toggling = true;
    private FakeMinecraft fake;
    private ToggleKeyMapping sneak;
    private KeyMapping[] keys;

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
    }

    @BeforeEach
    void start() throws ReflectiveOperationException {
        sneak = FakeMinecraft.toggle("key.sneak", "key.keyboard.left.shift", () -> toggling);
        fake = new FakeMinecraft(sneak);
        keys = fake.game.options.keyMappings;
    }

    @AfterEach
    void stop() throws ReflectiveOperationException {
        fake.close();
    }

    @Test
    void putsASneakThatWasOnBackOn() {
        sneak.setDown(true);
        toggles.save(keys);
        ToggleKeys.letGo(sneak);
        sneak.setDown(true);
        ToggleKeys.letGo(sneak);
        assertFalse(sneak.isDown());
        toggles.restore(keys);
        assertTrue(sneak.isDown());
        toggles.save(keys);
        toggles.restore(keys);
        assertTrue(sneak.isDown());
    }

    @Test
    void turnsOffASneakThatOnlyTheToolTurnedOn() {
        toggles.save(keys);
        sneak.setDown(true);
        assertTrue(sneak.isDown());
        toggles.restore(keys);
        assertFalse(sneak.isDown());
    }

    @Test
    void leavesAKeyThatDoesNotToggleAsTheKeyboardHasIt() {
        toggling = false;
        sneak.setDown(true);
        toggles.save(keys);
        sneak.setDown(true);
        toggles.restore(keys);
        assertTrue(sneak.isDown());
    }

    @Test
    void letsGoOfAPlainKey() {
        fake.drop.setDown(true);
        ToggleKeys.letGo(fake.drop);
        assertFalse(fake.drop.isDown());
        assertEquals("key.keyboard.q", fake.drop.saveString());
    }
}
