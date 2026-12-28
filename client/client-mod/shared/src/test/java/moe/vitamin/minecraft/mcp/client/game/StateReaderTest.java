package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.capture.Sighting;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StateReaderTest {

    private static final String LONGER_THAN_A_LINE = "a".repeat(201);

    private FakeMinecraft fake;
    private Gui gui;

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
    }

    @BeforeEach
    void play() throws ReflectiveOperationException {
        fake = new FakeMinecraft();
        fake.window(1280, 720, 1280, 720, 640, 360);
        LocalPlayer player = fake.play();
        GameObjects.set(player, "level", fake.game.level);
        GameObjects.set(player, "position", Vec3.ZERO);
        GameObjects.set(player, "gameProfile", new GameProfile(new UUID(0, 1), "Player_1"));
        ClientPacketListener connection = GameObjects.withoutConstructor(ClientPacketListener.class);
        GameObjects.set(connection, "scoreboard", new Scoreboard());
        GameObjects.set(fake.game.level, "connection", connection);
        GameObjects.set(fake.game.level, "dimension", Level.OVERWORLD);
        gui = GameObjects.withoutConstructor(Gui.class);
        GameObjects.set(gui, "bossOverlay", new BossHealthOverlay(null));
        GameObjects.set(gui, "overlayMessageTime", 1);
        GameObjects.set(fake.game, "gui", gui);
    }

    @AfterEach
    void putBack() throws ReflectiveOperationException {
        fake.close();
    }

    @Test
    void saysOfTheHudAndOfTheScreenEachWhatWasLeftOutThere() throws ReflectiveOperationException {
        assertTruncated(false, false, "a", 1);
        assertTruncated(true, false, LONGER_THAN_A_LINE, 1);
        assertTruncated(false, true, "a", ClientState.MOST_SLOTS + 1);
        assertTruncated(true, true, LONGER_THAN_A_LINE, ClientState.MOST_SLOTS + 1);
    }

    @Test
    void saysThatTheHudWasCutWithoutAScreen() throws ReflectiveOperationException {
        GameObjects.set(gui, "overlayMessageString", Component.literal(LONGER_THAN_A_LINE));
        ClientState state = read();
        assertNull(state.screen());
        assertEquals("a".repeat(200), state.hud().actionBar());
        assertEquals(true, state.hud().truncated());
    }

    @Test
    void saysHowLargeTheGameDrawsNow() throws ReflectiveOperationException {
        GameObjects.set(gui, "overlayMessageString", Component.literal("a"));
        fake.window(1366, 768, 2732, 1536, 456, 256);
        GameObjects.set(fake.game.getWindow(), "guiScale", 6);
        assertEquals(new ClientState.Window(2732, 1536, 6, 456, 256), read().window());
    }

    private void assertTruncated(boolean hud, boolean screen, String actionBar, int slots)
            throws ReflectiveOperationException {
        GameObjects.set(gui, "overlayMessageString", Component.literal(actionBar));
        FakeMinecraft.Menu menu = new FakeMinecraft.Menu();
        for (int i = 0; i < slots; i++) {
            menu.add(new Slot(new SimpleContainer(1), 0, 8, 18));
        }
        fake.show(ContainerScreen.class, menu);
        ClientState state = read();
        assertEquals(hud, state.hud().truncated());
        assertEquals(screen, state.screen().truncated());
    }

    private static ClientState read() {
        return StateReader.read(new Sighting(
                new GameState(true, null, true, false, false, true, null, null, 1, null),
                new Place(ClientPhase.PLAY, 1, null, null, null), true, 0));
    }
}
