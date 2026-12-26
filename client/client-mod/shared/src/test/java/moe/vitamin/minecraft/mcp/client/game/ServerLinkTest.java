package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.GameVersion;
import moe.vitamin.minecraft.mcp.client.access.Place.ScreenKind;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import org.junit.jupiter.api.Test;

class ServerLinkTest {

    @Test
    void everyScreenThatShowsServerAddressesIsAMenu() throws ReflectiveOperationException {
        for (Class<? extends Screen> screen : List.of(TitleScreen.class, JoinMultiplayerScreen.class,
                DirectJoinServerScreen.class, editor())) {
            assertEquals(ScreenKind.MENU, kind(screen), screen.getName());
        }
        assertEquals(ScreenKind.CONNECTING, kind(ConnectScreen.class));
        assertEquals(ScreenKind.DISCONNECTED, kind(DisconnectedScreen.class));
        assertEquals(ScreenKind.OTHER, kind(PauseScreen.class));
        assertEquals(ScreenKind.OTHER, ServerLink.kind(null));
    }

    private static Class<? extends Screen> editor() throws ClassNotFoundException {
        String name = GameVersion.atLeast("1.21.11") ? "ManageServerScreen" : "EditServerScreen";
        return Class.forName(Screen.class.getPackageName() + "." + name).asSubclass(Screen.class);
    }

    private static ScreenKind kind(Class<? extends Screen> screen) throws ReflectiveOperationException {
        return ServerLink.kind(GameObjects.withoutConstructor(screen));
    }
}
