package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;
import static moe.vitamin.minecraft.mcp.smoke.Scene.requireEqual;

import java.util.List;
import java.util.Map;

final class HudChecks {

    private static final String BAR = "vitaminmcp:diagnose";
    private static final double NEAR = 0.01;

    private final Scene scene;

    HudChecks(Scene scene) {
        this.scene = scene;
    }

    void shows() {
        String player = scene.player();
        scene.server().run(List.of(
                "bossbar add " + BAR + " \"Wave 3\"",
                "bossbar set " + BAR + " max 4",
                "bossbar set " + BAR + " value 2",
                "bossbar set " + BAR + " players " + player,
                "scoreboard objectives add diagnose dummy \"Stats\"",
                "scoreboard players set Kills diagnose 12",
                "scoreboard players set Deaths diagnose 3",
                "scoreboard objectives setdisplay sidebar diagnose",
                "title " + player + " subtitle \"Hold on\"",
                "title " + player + " title \"Round two\""));
        Map<String, Object> hud = Await.until("the action bar to be on screen when the state is read",
                scene.patience().answers(), () -> {
                    scene.server().run(List.of("title " + player + " actionbar \"Ready\""));
                    Map<String, Object> read = hud();
                    return read.get("actionBar") == null ? null : read;
                });
        requireEqual("the action bar", "Ready", hud.get("actionBar"));
        requireEqual("the title", "Round two", hud.get("title"));
        requireEqual("the subtitle", "Hold on", hud.get("subtitle"));
        List<Object> bars = Json.array(hud.get("bossBars"));
        require(bars.size() == 1, "expected one boss bar: " + Json.write(bars));
        requireEqual("the boss bar's title", "Wave 3", Json.object(bars.getFirst()).get("title"));
        Object progress = Json.object(bars.getFirst()).get("progress");
        require(progress instanceof Number half && Math.abs(half.doubleValue() - 0.5) < NEAR,
                "the boss bar's progress is " + progress + ", expected 0.5");
        requireEqual("the sidebar", Map.of("title", "Stats", "lines", List.of(
                Map.of("text", "Kills", "score", "12"), Map.of("text", "Deaths", "score", "3"))),
                hud.get("sidebar"));
    }

    void forgets() {
        scene.server().run(List.of(
                "bossbar remove " + BAR,
                "scoreboard objectives remove diagnose",
                "title " + scene.player() + " clear"));
        Map<String, Object> hud = hud();
        requireEqual("the boss bars after they were removed", List.of(), hud.get("bossBars"));
        requireEqual("the sidebar after it was removed", null, hud.get("sidebar"));
        requireEqual("the title after it was cleared", null, hud.get("title"));
        requireEqual("the subtitle after it was cleared", null, hud.get("subtitle"));
        Await.until("the action bar to fade from the state", scene.patience().answers(),
                () -> hud().get("actionBar") == null ? true : null);
    }

    void position() {
        Map<String, Object> state = scene.state();
        Map<String, Object> seen = Json.object(state.get("player"));
        Map<String, Object> actual = scene.inspector().onServer(
                Map.of("kind", "player", "target", scene.player()));
        for (String axis : List.of("x", "y", "z")) {
            near("the player's " + axis, actual.get(axis), seen.get(axis));
        }
        near("the player's yaw", 0, seen.get("yaw"));
        near("the player's pitch", 0, seen.get("pitch"));
        requireEqual("the server's world", "world", actual.get("world"));
        requireEqual("the player's dimension", "minecraft:overworld", seen.get("dimension"));
        require(state.get("fps") instanceof Number fps && fps.intValue() > 0,
                "the frame rate is " + state.get("fps"));
    }

    private Map<String, Object> hud() {
        Map<String, Object> state = scene.state();
        require(state.get("hud") != null, "the state has no hud: " + state.keySet());
        return Json.object(state.get("hud"));
    }

    private static void near(String what, Object expected, Object actual) {
        require(expected instanceof Number wanted && actual instanceof Number got
                        && Math.abs(wanted.doubleValue() - got.doubleValue()) < NEAR,
                what + " is " + actual + ", expected " + expected);
    }
}
