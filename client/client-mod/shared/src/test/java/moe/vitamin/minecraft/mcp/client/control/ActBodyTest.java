package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import org.junit.jupiter.api.Test;

class ActBodyTest {

    private static final String HOLDER = "f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20";

    @Test
    void fillsInWhatIsLeftOut() {
        ActRequest request = request("""
                {"type":"press","key":"key.use"},{"type":"slot","slot":3},{"type":"widget","label":"OK"},
                {"type":"look_entity","x":1,"y":2,"z":3},{"type":"look_block","block":"1 2 3"}""");
        assertEquals(0, request.holdMillis());
        assertEquals(List.of(
                new ActStep.Press("key.use", 1, List.of(), null, null),
                new ActStep.Slot(3, "key.mouse.left", List.of()),
                new ActStep.Widget("OK", null),
                new ActStep.LookEntity(1, 2, 3, 2.0, null),
                new ActStep.LookBlock("1 2 3", null)), request.steps());
    }

    @Test
    void isForAPlayerWhoIsInUnlessItSaysJoining() {
        String widget = "{\"type\":\"widget\",\"label\":\"OK\"}";
        assertFalse(request(widget).joining());
        assertTrue(joining("true", widget).joining());
        assertFalse(joining("false", "{\"type\":\"slot\",\"slot\":1}").joining());
        for (String[] refused : new String[][] {
                {"true", "{\"type\":\"slot\",\"slot\":1}"}, {"\"yes\"", widget}, {"1", widget}}) {
            assertEquals(400, assertThrows(Refusal.class, () -> joining(refused[0], refused[1])).status());
        }
    }

    @Test
    void refusesStepsItDoesNotUnderstand() {
        for (String step : List.of(
                "{\"type\":\"jump\"}",
                "{\"type\":\"wait\"}",
                "{\"type\":\"wait\",\"ticks\":1,\"seconds\":1}",
                "{\"type\":\"press\",\"key\":\"key.use\",\"until\":\"broken\"}",
                "{\"type\":\"press\",\"key\":\"key.use\",\"expect\":{}}",
                "{\"type\":\"press\",\"key\":\"key.use\",\"expect\":{\"screenOpen\":\"yes\"}}",
                "{\"type\":\"press\",\"key\":\"key.use\",\"expect\":{\"screenOpen\":true,\"near\":1}}",
                "{\"type\":\"press\",\"key\":\"key.use\",\"modifiers\":\"shift\"}",
                "{\"type\":\"press\",\"key\":\"key.keyboard.left.shift\",\"modifiers\":[\"shift\"]}",
                "{\"type\":\"down\",\"key\":\"key.mouse.left\"},{\"type\":\"slot\",\"slot\":1}",
                "{\"type\":\"down\",\"key\":\"key.mouse.left\"},{\"type\":\"widget\",\"label\":\"OK\"}",
                "{\"type\":\"up\",\"key\":\"key.use\"}",
                "{\"type\":\"slot\",\"slot\":-1}",
                "{\"type\":\"slot\",\"slot\":1.5}",
                "{\"type\":\"slot\",\"slot\":1,\"key\":\"key.keyboard.e\"}",
                "{\"type\":\"slot\",\"slot\":1,\"key\":\"key.hotbar.10\"}",
                "{\"type\":\"text\",\"text\":\"\"}",
                "{\"type\":\"text\",\"text\":\"a\\nb\"}",
                "{\"type\":\"scroll\",\"amount\":0}",
                "{\"type\":\"look_block\",\"block\":\"1 2\"}",
                "{\"type\":\"look_entity\",\"x\":1,\"y\":2,\"z\":3,\"entityType\":\"villager\"}")) {
            Refusal refusal = assertThrows(Refusal.class, () -> request(step), step);
            assertEquals(400, refusal.status(), step);
        }
        assertTrue(assertThrows(Refusal.class, () -> request("{\"type\":\"wait\",\"ticks\":1},{\"type\":\"wait\"}"))
                .getMessage().startsWith("steps[1]"));
    }

    @Test
    void aProxyCommandComesAlone() {
        String command = "{\"type\":\"proxy_command\",\"command\":\"/server survival\"}";
        assertEquals(List.of(new ActStep.ProxyCommand("server survival")), request(command).steps());
        for (String steps : List.of(command + "," + command, "{\"type\":\"wait\",\"ticks\":1}," + command,
                "{\"type\":\"proxy_command\"}", "{\"type\":\"proxy_command\",\"command\":null}",
                "{\"type\":\"proxy_command\",\"command\":1}", "{\"type\":\"proxy_command\",\"command\":\"/\"}",
                "{\"type\":\"proxy_command\",\"command\":\"a\\nb\"}",
                "{\"type\":\"proxy_command\",\"command\":\"server a\",\"server\":\"a\"}")) {
            assertEquals(400, assertThrows(Refusal.class, () -> request(steps), steps).status(), steps);
        }
        assertEquals(400, assertThrows(Refusal.class, () -> joining("true", command)).status());
    }

    @Test
    void takesOnlyCoordinatesInsideThePicture() {
        assertEquals(1, moved("0", "719.5").steps().size());
        for (String[] outside : new String[][] {{"1280", "1"}, {"1", "720"}, {"-1", "1"}, {"1", "-0.5"}}) {
            assertEquals(400, assertThrows(Refusal.class, () -> moved(outside[0], outside[1])).status());
        }
        assertEquals(400, assertThrows(Refusal.class, () -> request("{\"type\":\"move\",\"x\":1,\"y\":1}")).status());
    }

    private static ActRequest moved(String x, String y) {
        return ActBody.request("{\"holder\":\"" + HOLDER + "\",\"visit\":3,\"width\":1280,\"height\":720,\"steps\":["
                + "{\"type\":\"move\",\"x\":" + x + ",\"y\":" + y + "}]}");
    }

    private static ActRequest joining(String joining, String steps) {
        return ActBody.request("{\"holder\":\"" + HOLDER + "\",\"visit\":3,\"joining\":" + joining
                + ",\"steps\":[" + steps + "]}");
    }

    private static ActRequest request(String steps) {
        return ActBody.request("{\"holder\":\"" + HOLDER + "\",\"visit\":3,\"steps\":[" + steps + "]}");
    }
}
