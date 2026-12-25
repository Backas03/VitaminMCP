package moe.vitamin.minecraft.mcp.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import org.junit.jupiter.api.Test;

class InputScriptTest {

    @Test
    void holdsModifiersAroundThePressedKey() {
        InputScript script = InputScript.parse("""
                {"steps":[{"type":"press","key":"key.mouse.left","ticks":2,"modifiers":["shift","control"]}]}""");
        assertEquals(List.of(
                new InputStep.Down("key.keyboard.left.shift"),
                new InputStep.Down("key.keyboard.left.control"),
                new InputStep.Down("key.mouse.left"),
                new InputStep.Wait(2),
                new InputStep.Up("key.mouse.left"),
                new InputStep.Up("key.keyboard.left.control"),
                new InputStep.Up("key.keyboard.left.shift")), script.steps());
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
                new InputStep.Down("key.keyboard.w"),
                new InputStep.Wait(5),
                new InputStep.Up("key.keyboard.w"),
                new InputStep.Move(640, 359.5),
                new InputStep.Down("key.keyboard.t"),
                new InputStep.Wait(1),
                new InputStep.Up("key.keyboard.t"),
                new InputStep.Text("안녕 /list")), script.steps());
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
                "{\"steps\":[{\"type\":\"up\",\"key\":\"key.keyboard.w\"}]}",
                "{\"steps\":[{\"type\":\"down\",\"key\":\"key.keyboard.w\"},"
                        + "{\"type\":\"press\",\"key\":\"key.keyboard.w\"}]}",
                "{\"steps\":[{\"type\":\"wait\",\"ticks\":1200},{\"type\":\"wait\",\"ticks\":1}]}")) {
            Refusal refusal = assertThrows(Refusal.class, () -> InputScript.parse(body), body);
            assertEquals(400, refusal.status(), body);
        }
    }
}
