package moe.vitamin.minecraft.mcp.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import org.junit.jupiter.api.Test;

class InputScriptTest {

    @Test
    void readsTheModifiersOfAPress() {
        InputScript script = InputScript.parse("""
                {"steps":[{"type":"press","key":"key.mouse.left","ticks":2,"modifiers":["shift","control"]}]}""");
        assertEquals(List.of(new ActStep.Press("key.mouse.left", 2, List.of("shift", "control"), null, null)),
                script.steps());
        assertEquals(2, script.ticks());
    }

    @Test
    void readsEveryStepType() {
        InputScript script = InputScript.parse("""
                {"steps":[
                  {"type":"down","key":"key.keyboard.w"},
                  {"type":"wait","ticks":5},
                  {"type":"up","key":"key.keyboard.w"},
                  {"type":"move","x":640,"y":359.5},
                  {"type":"press","key":"key.keyboard.t"},
                  {"type":"text","text":"안녕 /list"}]}""");
        assertEquals(List.of(
                new ActStep.Down("key.keyboard.w"),
                new ActStep.Wait(5),
                new ActStep.Up("key.keyboard.w"),
                new ActStep.Move(640, 359.5),
                new ActStep.Press("key.keyboard.t", 1, List.of(), null, null),
                new ActStep.Text("안녕 /list")), script.steps());
        assertEquals(6, script.ticks());
    }

    @Test
    void refusesWhatItCannotRun() {
        for (String body : List.of(
                "",
                "[]",
                "{}",
                "{\"steps\":[]}",
                "{\"steps\":[1]}",
                "{\"steps\":[{\"type\":\"jump\"}]}",
                "{\"steps\":[{\"type\":\"press\"}]}",
                "{\"steps\":[{\"type\":\"press\",\"key\":7}]}",
                "{\"steps\":[{\"type\":\"press\",\"key\":\"key.keyboard.w\",\"ticks\":0}]}",
                "{\"steps\":[{\"type\":\"press\",\"key\":\"key.keyboard.w\",\"ticks\":1.5}]}",
                "{\"steps\":[{\"type\":\"press\",\"key\":\"key.keyboard.w\",\"modifiers\":[\"hyper\"]}]}",
                "{\"steps\":[{\"type\":\"press\",\"key\":\"key.keyboard.w\",\"modifiers\":[null]}]}",
                "{\"steps\":[{\"type\":\"move\",\"x\":1}]}",
                "{\"steps\":[{\"type\":\"proxy_command\",\"command\":\"server survival\"}]}",
                "{\"steps\":[{\"type\":\"up\",\"key\":\"key.keyboard.w\"}]}",
                "{\"steps\":[{\"type\":\"down\",\"key\":\"key.keyboard.w\"},"
                        + "{\"type\":\"press\",\"key\":\"key.keyboard.w\"}]}",
                "{\"steps\":[{\"type\":\"wait\",\"ticks\":1200},{\"type\":\"wait\",\"ticks\":1}]}")) {
            Refusal refusal = assertThrows(Refusal.class, () -> InputScript.parse(body), body);
            assertEquals(400, refusal.status(), body);
        }
    }
}
