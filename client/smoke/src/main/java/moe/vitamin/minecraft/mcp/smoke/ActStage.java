package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

record ActStage(Scene scene, Mcp mcp, String session, ServerLog log, ModConfigFile config, String mc) {

    static final String FLOOR = "fill -6 149 -6 6 149 30 minecraft:stone";
    String player() {
        return scene.player();
    }

    Transport server() {
        return scene.server();
    }

    ClientControl control() {
        return scene.client().control();
    }

    void reset() {
        closeScreens();
        server().run(List.of(
                "gamemode survival " + player(),
                "clear " + player(),
                "execute as @e[type=!minecraft:player] run kill @s",
                "fill -6 150 -6 6 155 30 minecraft:air",
                FLOOR,
                "tp " + player() + " 0.5 150 0.5 0 0"));
        server().awaitPlayerAt(player(), 0.5, 150, 0.5);
        server().awaitTicks(2);
    }

    void closeScreens() {
        control().awaitNextFrame();
        if (scene.screen() == null) {
            return;
        }
        Await.until("every screen to close", scene.patience().loads(), () -> {
            if (hasDialogs()) {
                server().run(List.of("dialog clear " + player()));
                server().awaitTicks(2);
            }
            if (scene.screen() == null) {
                return true;
            }
            control().inputUnlessLoading(
                    List.of(Map.of("type", "press", "key", "key.keyboard.escape", "ticks", 1)));
            server().awaitTicks(2);
            return scene.screen() == null ? true : null;
        });
    }

    private boolean hasDialogs() {
        return McVersion.atLeast(mc, "1.21.6");
    }

    @SafeVarargs
    @SuppressWarnings("varargs")
    final Mcp.Reply send(Map<String, Object>... actions) {
        return mcp.call(ActCalls.TOOL, ActCalls.arguments(session, List.of(actions)));
    }

    @SafeVarargs
    @SuppressWarnings("varargs")
    final void act(Map<String, Object>... actions) {
        Mcp.Reply reply = send(actions);
        require(!reply.error(), ActCalls.TOOL + " " + Json.write(List.of(actions)) + " failed: " + reply.text());
    }

    void open(String command, String title) {
        reset();
        act(ActCalls.command(command));
        scene.awaitScreen("/" + command + " to open a screen",
                screen -> screen != null && (title == null || screen.contains(title)));
    }

    List<Map<String, Object>> slots() {
        Map<String, Object> state = scene.state();
        require(state.get("screen") != null, "the state has no screen: " + Json.write(state));
        return Json.array(Json.object(state.get("screen")).get("slots")).stream().map(Json::object).toList();
    }

    MenuPicture.Area slot(int number) {
        return slots().stream().map(MenuPicture.Area::of).filter(area -> area.slot() == number).findFirst()
                .orElseThrow(() -> new SmokeException("the state has no slot " + number));
    }

    void keepPicture(String name) {
        Path file = scene.shots().beside("pictures").resolve(name + ".png");
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, control().screenshot().png());
        } catch (IOException e) {
            throw new SmokeException("cannot keep the picture " + file + ": " + e);
        }
    }

    BufferedImage picture() {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(control().screenshot().png()));
            require(image != null, "the screenshot is not an image");
            return image;
        } catch (IOException e) {
            throw new SmokeException("unreadable screenshot: " + e);
        }
    }

    Walker walker() {
        return new Walker(server(), player(), control(), scene.patience().answers());
    }

    void reaches(String condition, String otherwise) {
        require(server().reaches(condition, scene.patience().answers()), otherwise);
    }

    static Map<String, Object> down(String key) {
        return Map.of("type", "down", "key", key);
    }
}

