package moe.vitamin.minecraft.mcp.testkit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ActStepResult;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;
import org.junit.jupiter.api.Test;

class ClientActionsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ActExpect PLAYING = ActExpect.ofScreenOpen(false);
    private static final ActExpect ANY_SCREEN = ActExpect.ofScreenOpen(true);
    private static final ActExpect LOOKED = ActExpect.lookedEntity();
    private static final ClientActions.Pictures DOUBLED = (picture, x, y) ->
            new ClientActions.Pixel(x * 2, y * 2, 2560, 1440);

    @Test
    void everyActionBecomesTheInputsAPlayerWouldMake() {
        Map<String, List<ActStep>> expected = new LinkedHashMap<>();
        expected.put("{'action':'command','command':'shop buy'}", typed("/shop buy"));
        expected.put("{'action':'command','command':'/shop'}", typed("/shop"));
        expected.put("{'action':'command','command':'//wand'}", typed("//wand"));
        expected.put("{'action':'chat','message':'안녕 hi'}", typed("안녕 hi"));
        expected.put("{'action':'close_menu'}", List.of(closing("key.keyboard.escape")));
        expected.put("{'action':'use_block','x':0,'y':-61,'z':2}", List.of(
                new ActStep.LookBlock("0 -61 2", null),
                press("key.use", ActExpect.ofBlock("0 -61 2", null))));
        expected.put("{'action':'use_block','x':0,'y':151,'z':2,'face':'NORTH','sneak':true}",
                sneaking(new ActStep.LookBlock("0 151 2", "north"),
                        press("key.use", ActExpect.ofBlock("0 151 2", "north"))));
        expected.put("{'action':'place_block','x':0,'y':151,'z':2,'sneak':false}", List.of(
                new ActStep.LookBlock("0 151 2", "up"),
                press("key.use", ActExpect.ofBlock("0 151 2", "up"))));
        expected.put("{'action':'break_block','x':0,'y':151,'z':2}", breaking(600));
        expected.put("{'action':'break_block','x':0,'y':151,'z':2.0,'ticks':40}", breaking(40));
        expected.put("{'action':'use_entity','x':4.5,'y':150,'z':0.5}", List.of(
                new ActStep.LookEntity(4.5, 150, 0.5, 2.0, null), press("key.use", LOOKED)));
        expected.put("{'action':'attack_entity','x':4.5,'y':150,'z':0.5,'radius':3,"
                + "'entityType':'PLAYER','sneak':true}", sneaking(
                new ActStep.LookEntity(4.5, 150, 0.5, 3.0, "minecraft:player"),
                press("key.attack", LOOKED)));
        expected.put("{'action':'use_entity','x':1,'y':2,'z':3,'entityType':'mod:Thing'}",
                List.of(new ActStep.LookEntity(1, 2, 3, 2.0, "mod:thing"),
                        press("key.use", LOOKED)));
        expected.put("{'action':'look_at','x':0.5,'y':151.5,'z':-2.5}",
                List.of(new ActStep.Look(0.5, 151.5, -2.5)));
        expected.put("{'action':'hold_item','slot':0}", List.of(press("key.hotbar.1", PLAYING)));
        expected.put("{'action':'hold_item','slot':8}", List.of(press("key.hotbar.9", PLAYING)));
        expected.put("{'action':'drop_item'}", List.of(new ActStep.Press(
                "key.drop", 1, List.of("control"), null, PLAYING)));
        expected.put("{'action':'drop_item','count':2}",
                List.of(press("key.drop", PLAYING), press("key.drop", PLAYING)));
        expected.put("{'action':'jump'}", List.of(press("key.jump", PLAYING)));
        expected.put("{'action':'press_key','key':'key.inventory'}",
                List.of(press("key.inventory", null)));
        expected.put("{'action':'press_key','key':'key.forward','ticks':20,"
                + "'modifiers':['shift','ALT']}", List.of(new ActStep.Press(
                "key.forward", 20, List.of("shift", "alt"), null, null)));
        expected.put("{'action':'type_text','text':' 이름'}", List.of(new ActStep.Text(" 이름")));
        expected.put("{'action':'click_widget','label':'확인'}",
                List.of(new ActStep.Widget("확인", null)));
        expected.put("{'action':'click_widget','label':'Done','index':1}",
                List.of(new ActStep.Widget("Done", 1)));
        expected.put("{'action':'click_at','x':10,'y':20.5,'picture':'p'}", List.of(
                new ActStep.Move(20, 41), press("key.mouse.left", ANY_SCREEN)));
        expected.put("{'action':'click_at','x':1,'y':2,'picture':'p','button':'right',"
                + "'modifiers':['shift']}", List.of(new ActStep.Move(2, 4), new ActStep.Press(
                "key.mouse.right", 1, List.of("shift"), null, ANY_SCREEN)));
        expected.put("{'action':'scroll','amount':-1,'x':1,'y':2,'picture':'p'}",
                List.of(new ActStep.Move(2, 4), new ActStep.Scroll(-1)));
        expected.put("{'action':'scroll','amount':3}", List.of(new ActStep.Scroll(3)));

        expected.forEach((step, inputs) -> {
            assertEquals(inputs, ClientActions.all(array(step), DOUBLED).inputs(), step);
            assertEquals(inputs, ClientActions.one(json(step), DOUBLED).inputs(), step);
        });
        assertEquals(List.of(new ActStep.Wait(7)),
                ClientActions.all(array("{'action':'wait_ticks','ticks':7}"), DOUBLED).inputs());
        for (String action : ClientActions.names().stream().filter(ClientActions::knows).toList()) {
            assertTrue(action.equals("click_slot") || action.equals("wait_ticks") || expected.keySet()
                    .stream().anyMatch(step -> step.contains("'action':'" + action + "'")), action);
        }
    }

    @Test
    void everyActionForAScreenCanBeSentWhileThePlayerIsJoining() {
        Map<String, JsonNode> steps = new LinkedHashMap<>();
        for (JsonNode step : array(
                "{'action':'press_key','key':'key.keyboard.enter','ticks':2,'modifiers':['shift']}",
                "{'action':'type_text','text':'yes'}",
                "{'action':'click_widget','label':'Proceed'}",
                "{'action':'click_at','x':10,'y':20,'picture':'p','button':'right'}",
                "{'action':'scroll','amount':-1,'x':10,'y':20,'picture':'p'}",
                "{'action':'wait_ticks','ticks':5}")) {
            steps.put(step.path("action").asText(), step);
        }
        assertEquals(List.copyOf(steps.keySet()), ClientActions.onAScreen());
        steps.forEach((action, step) -> {
            ClientActions.Plan plan =
                    ClientActions.all(MAPPER.createArrayNode().add(step), DOUBLED);
            assertDoesNotThrow(() -> new ActRequest("f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20", 0, 3,
                    true, plan.width(), plan.height(), plan.inputs()), action);
        });
    }

    @Test
    void everyKindOfSlotClickPressesItsOwnKey() {
        Map<String, ActStep> clicks = new LinkedHashMap<>();
        clicks.put("left", slot("key.mouse.left"));
        clicks.put("RIGHT", slot("key.mouse.right"));
        clicks.put("shift_left", slot("key.mouse.left", "shift"));
        clicks.put("shift_right", slot("key.mouse.right", "shift"));
        clicks.put("drop", slot("key.drop"));
        clicks.put("drop_all", slot("key.drop", "control"));
        clicks.put("swap_offhand", slot("key.swapOffhand"));
        for (int number = 1; number <= 9; number++) {
            clicks.put("number_" + number, slot("key.hotbar." + number));
        }

        clicks.forEach((click, expected) -> assertEquals(List.of(expected), ClientActions.all(
                array("{'action':'click_slot','slot':13,'click':'" + click + "'}"), DOUBLED)
                .inputs(), click));
        assertEquals(List.of(slot("key.mouse.left")), ClientActions.all(
                array("{'action':'click_slot','slot':13}"), DOUBLED).inputs());
        assertEquals(ClientActions.CLICKS.size(), clicks.size());
    }

    @Test
    void aStepThatCannotBeUsedIsNamedWithTheReason() {
        Map<String, String> refusals = new LinkedHashMap<>();
        refusals.put("{'action':'click_slot'}", "step needs 'slot'");
        refusals.put("{'action':'click_slot','slot':'13'}", "'slot' must be a whole number");
        refusals.put("{'action':'click_slot','slot':1.5}", "'slot' must be a whole number");
        refusals.put("{'action':'click_slot','slot':-1}", "slot must not be negative");
        refusals.put("{'action':'click_slot','slot':1,'click':'double'}", "'click' must be one of");
        refusals.put("{'action':'click_slot','slot':1,'clik':'right'}", "not 'clik'");
        refusals.put("{'action':'click_slot','slot':1,'client':'paired'}", "not 'client'");
        refusals.put("{'action':'use_block','x':1,'y':2,'z':3,'face':'top'}", "face must be");
        refusals.put("{'action':'use_block','x':1,'y':2,'z':3,'sneak':'yes'}", "'sneak' must be");
        refusals.put("{'action':'use_block','x':1.5,'y':2,'z':3}", "'x' must be a whole number");
        refusals.put("{'action':'use_entity','x':1,'y':2,'z':3,'radius':99}", "radius must be");
        refusals.put("{'action':'hold_item','slot':9}", "'slot' must be from 0 to 8");
        refusals.put("{'action':'drop_item','count':0}", "'count' must be from 1 to 99");
        refusals.put("{'action':'command','command':''}", "'command' must be text");
        refusals.put("{'action':'command','command':'a\\nb'}", "control characters");
        refusals.put("{'action':'chat','message':'/op me'}", "Use the command action");
        refusals.put("{'action':'chat','message':' /op me'}", "Use the command action");
        refusals.put("{'action':'press_key','key':'key.use','ticks':0}", "ticks must be");
        refusals.put("{'action':'press_key','key':'key.use','modifiers':'shift'}",
                "'modifiers' must be an array");
        refusals.put("{'action':'press_key','key':'key.use','modifiers':['super']}",
                "modifiers must be some of");
        refusals.put("{'action':'click_at','x':1,'y':2}", "'picture' is missing");
        refusals.put("{'action':'click_at','picture':'p','y':2}", "step needs 'x'");
        refusals.put("{'action':'scroll','amount':1,'x':1,'y':2}", "'picture' is missing");
        refusals.put("{'action':'scroll','amount':0}", "amount must be");
        refusals.put("{'action':'move_to','x':1,'y':2,'z':3}", "no pathfinding");
        refusals.put("{'action':'sneak','state':'on'}", "'sneak': true");
        refusals.put("{'action':'sprint'}", "cannot do 'sprint'");
        refusals.put("{'action':'spawn'}", "joins the server");
        refusals.put("{'action':'despawn'}", "leaves the server");
        refusals.put("{'action':'assert_reachable'}", "bot's pathfinding");
        refusals.put("{'action':'wait_for'}", "not 'wait_for'");
        refusals.put("{}", "not ''");

        refusals.forEach((step, why) -> {
            String said = refusal(() -> ClientActions.all(
                    array("{'action':'jump'}", step), DOUBLED));
            assertTrue(said.startsWith("step 2 ('"), said);
            assertTrue(said.contains(why), said);
        });
        for (String steps : List.of("[]", "{}", "'jump'", "null")) {
            assertTrue(refusal(() -> ClientActions.all(json(steps), DOUBLED))
                    .startsWith("'steps' must be an array"));
        }
        assertTrue(refusal(() -> ClientActions.all(null, DOUBLED)).startsWith("'steps' must be"));
    }

    @Test
    void aScenarioStepLeavesOutWhatOnlyTheScenarioReads() {
        assertEquals(typed("hi"), ClientActions.one(json("{'action':'chat','client':'paired',"
                + "'message':'hi','timeoutMillis':100}"), DOUBLED).inputs());
        String said = refusal(() -> ClientActions.one(
                json("{'action':'jump','client':'paired','timeoutMillis':100}"), DOUBLED));
        assertTrue(said.startsWith("'jump' takes [] for a real client, not 'timeoutMillis'"), said);
        String wait = refusal(() -> ClientActions.one(
                json("{'action':'wait_ticks','client':'paired','ticks':5}"), DOUBLED));
        assertTrue(wait.contains("wait_for"), wait);
    }

    @Test
    void theStepThatGoesOverALimitIsTheOneNamed() {
        String breaking = "{'action':'break_block','x':1,'y':2,'z':3}";
        assertEquals(2, ClientActions.all(array(breaking, breaking), DOUBLED).actions().size());
        String ticks = refusal(() -> ClientActions.all(
                array(breaking, breaking, "{'action':'jump'}", breaking), DOUBLED));
        assertTrue(ticks.startsWith("step 3 ('jump'): with this step the call may take 1201"),
                ticks);

        String[] commands = new String[41];
        java.util.Arrays.fill(commands, "{'action':'command','command':'spawn'}");
        String inputs = refusal(() -> ClientActions.all(array(commands), DOUBLED));
        assertTrue(inputs.startsWith("step 41 ('command'): with this step the call needs more"),
                inputs);
    }

    @Test
    void picturesOfTwoWindowSizesCannotBeUsedTogether() {
        ClientActions.Pictures pictures = (picture, x, y) -> new ClientActions.Pixel(
                x, y, picture.equals("small") ? 854 : 1920, picture.equals("small") ? 480 : 1080);
        String small = "{'action':'click_at','x':1,'y':2,'picture':'small'}";

        ClientActions.Plan plan = ClientActions.all(array(small, "{'action':'jump'}", small),
                pictures);
        assertEquals(List.of(854, 480), List.of(plan.width(), plan.height()));
        assertEquals(null, ClientActions.all(array("{'action':'jump'}"), pictures).width());

        String said = refusal(() -> ClientActions.all(array(small,
                "{'action':'scroll','amount':1,'x':1,'y':2,'picture':'large'}"), pictures));
        assertTrue(said.startsWith("step 2 ('scroll'): its picture is 1920x1080"), said);
    }

    @Test
    void everyInputLeadsBackToTheStepItCameFrom() {
        ClientActions.Plan plan = ClientActions.all(array("{'action':'jump'}",
                "{'action':'command','command':'shop'}", "{'action':'click_slot','slot':1}"),
                DOUBLED);
        List<Integer> steps = new ArrayList<>();
        List<ActStepResult> results = new ArrayList<>();
        for (int input = 0; input < plan.inputs().size(); input++) {
            steps.add(plan.actionAt(input));
            results.add(new ActStepResult("n" + input, null, null, null, null, null));
        }

        assertEquals(List.of(0, 1, 1, 1, 1, 1, 2), steps);
        assertEquals(2, plan.actionAt(7));
        assertEquals(results.subList(1, 6), plan.of(1, results));
        assertEquals(results.subList(1, 3), plan.of(1, results.subList(0, 3)));
        assertEquals(List.of(), plan.of(2, results.subList(0, 3)));
    }

    @Test
    void theWaitsAndRejoinBelongToClientActAndNotToWhatAScenarioPresses() {
        assertEquals(List.of("client_settled", "client_pack_loaded", "client_screen_open",
                "rejoin"), ClientActions.names().stream()
                        .filter(action -> !ClientActions.knows(action)).toList());
        assertTrue(ClientActions.usage().endsWith("wait_ticks(ticks), "
                + "client_settled(timeoutMillis?), client_pack_loaded(timeoutMillis?), "
                + "client_screen_open(title?, timeoutMillis?), rejoin()"), ClientActions.usage());
        assertFalse(ClientActions.controls(json("[{'action':'rejoin','client':'paired'}]")));
    }

    @Test
    void aCallWithWaitsIsSentInPartsThatEachEndWithAWait() {
        ClientActions.Plan plan = ClientActions.all(array(
                "{'action':'click_at','x':1,'y':2,'picture':'p'}",
                "{'action':'client_screen_open','title':'Shop','timeoutMillis':2000}",
                "{'action':'client_settled','timeoutMillis':1000}",
                "{'action':'jump'}",
                "{'action':'command','command':'shop'}"), DOUBLED);

        assertEquals(Map.of(1, new WaitRequest("screen_open", "Shop", 2_000),
                2, new WaitRequest("settled", null, 1_000)), plan.waits());
        assertEquals(List.of("click_at", "jump", "command"), plan.pressing());
        List<ClientActions.Plan> parts = plan.parts();
        assertEquals(List.of(List.of("click_at", "client_screen_open"), List.of("client_settled"),
                List.of("jump", "command")),
                parts.stream().map(ClientActions.Plan::actions).toList());
        assertEquals(List.of(new ActStep.Move(2, 4), press("key.mouse.left", ANY_SCREEN)),
                parts.get(0).inputs());
        assertEquals(List.of(2, 2), parts.get(0).ends());
        assertEquals(List.of(2560, 1440), List.of(parts.get(0).width(), parts.get(0).height()));
        assertEquals("screen_open", parts.get(0).waitAtTheEnd().condition());
        assertEquals(List.of(new ActStep.Wait(1)), parts.get(1).inputs());
        assertEquals("settled", parts.get(1).waitAtTheEnd().condition());
        assertEquals(null, parts.get(1).width());
        assertEquals(6, parts.get(2).inputs().size());
        assertEquals(List.of(1, 6), parts.get(2).ends());
        assertEquals(null, parts.get(2).waitAtTheEnd());
        assertEquals(null, parts.get(2).width());
        assertEquals(plan.inputs(), parts.stream().flatMap(part -> part.inputs().stream()).toList());

        ClientActions.Plan first = ClientActions.all(
                array("{'action':'client_pack_loaded'}", "{'action':'jump'}"), DOUBLED);
        assertEquals(List.of(new ActStep.Wait(1)), first.parts().get(0).inputs());
        assertEquals(2, first.parts().size());
        ClientActions.Plan none = ClientActions.all(array("{'action':'jump'}"), DOUBLED);
        assertEquals(List.of(none), none.parts());
    }

    @Test
    void waitsWithoutATimeShareWhatIsLeftOfTheCall() {
        String settled = "{'action':'client_settled'}";
        String breaking = "{'action':'break_block','x':1,'y':2,'z':3,'ticks':%d}";

        assertEquals(List.of(50_000), waiting(settled));
        assertEquals(List.of(25_000, 25_000), waiting(settled, settled));
        assertEquals(List.of(20_000, 15_000, 15_000), waiting(
                "{'action':'client_settled','timeoutMillis':20000}", settled, settled));
        assertEquals(List.of(29_900), waiting(breaking.formatted(600), "{'action':'jump'}",
                "{'action':'jump'}", settled));
        assertEquals(List.of(50_000), waiting(breaking.formatted(200), settled));
        assertEquals(List.of(50_000),
                waiting("{'action':'client_settled','timeoutMillis':50000}"));
        assertEquals(List.of(10_000, 10_000, 10_000, 10_000, 10_000),
                waiting(settled, settled, settled, settled, settled));
    }

    @Test
    void aCallThatWouldWaitTooLongIsRefusedWithItsSum() {
        String breaking = "{'action':'break_block','x':1,'y':2,'z':3}";
        String settled = "{'action':'client_settled'}";
        String most = "The most is 50000 ms of waiting and 60000 ms in all, and break_block counts "
                + "as 30000 ms unless 'ticks' says less.";
        Map<List<String>, String> refusals = new LinkedHashMap<>();
        refusals.put(List.of("{'action':'client_settled','timeoutMillis':30000}",
                "{'action':'client_pack_loaded','timeoutMillis':20001}"),
                "the waits may take 50001 ms and the other steps 0 ms, 50001 ms in all. ");
        refusals.put(List.of(breaking, "{'action':'client_settled','timeoutMillis':30001}"),
                "the waits may take 30001 ms and the other steps 30000 ms, 60001 ms in all. ");
        refusals.put(List.of("{'action':'client_settled','timeoutMillis':50000}", settled),
                "the waits may take 50000 ms and the other steps 0 ms, 50000 ms in all, which "
                        + "leaves nothing for a wait without 'timeoutMillis'. ");
        refusals.put(List.of("{'action':'client_settled','timeoutMillis':49999}", settled,
                settled), "which leaves nothing for a wait without 'timeoutMillis'. ");
        refusals.forEach((steps, why) -> {
            String said = refusal(() -> ClientActions.all(
                    array(steps.toArray(String[]::new)), DOUBLED));
            assertTrue(said.contains(why) && said.contains(most), said);
        });

        String six = refusal(() -> ClientActions.all(
                array(settled, settled, settled, settled, settled, settled), DOUBLED));
        assertTrue(six.startsWith("step 6 ('client_settled'): a call waits 5 times at most"), six);
    }

    @Test
    void aWaitOrRejoinThatCannotBeUsedIsNamedWithTheReason() {
        Map<String, String> refusals = new LinkedHashMap<>();
        refusals.put("{'action':'client_settled','title':'Shop'}", "not 'title'");
        refusals.put("{'action':'client_settled','client':'paired'}", "not 'client'");
        refusals.put("{'action':'client_settled','timeoutMillis':0}", "timeoutMillis must be");
        refusals.put("{'action':'client_settled','timeoutMillis':60001}", "timeoutMillis must be");
        refusals.put("{'action':'client_settled','timeoutMillis':1.5}", "must be a whole number");
        refusals.put("{'action':'client_screen_open','title':''}", "'title' must be text");
        refusals.put("{'action':'client_disconnected'}", "not 'client_disconnected'");
        refusals.put("{'action':'rejoin'}", "it has to be the only step of its call");
        refusals.put("{'action':'rejoin','address':'example.org'}", "not 'address'");
        refusals.forEach((step, why) -> {
            String said = refusal(() -> ClientActions.all(
                    array("{'action':'jump'}", step), DOUBLED));
            assertTrue(said.startsWith("step 2 ('") && said.contains(why), said);
        });
        assertTrue(refusal(() -> ClientActions.all(
                array("{'action':'rejoin'}", "{'action':'jump'}"), DOUBLED))
                .startsWith("step 1 ('rejoin'): it has to be the only step"));

        ClientActions.Plan rejoin = ClientActions.all(array("{'action':'rejoin'}"), DOUBLED);
        assertTrue(rejoin.isOnly("rejoin"));
        assertEquals(List.of(), rejoin.inputs());
    }

    private static List<Integer> waiting(String... steps) {
        ClientActions.Plan plan = ClientActions.all(array(steps), DOUBLED);
        return plan.waits().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(wait -> wait.getValue().timeoutMillis()).toList();
    }

    @Test
    void onlyAScenarioWhoseClientStepsPressSomethingControlsAClient() {
        assertTrue(ClientActions.controls(json(
                "[{'action':'console'},{'action':'jump','client':'paired'}]")));
        assertTrue(ClientActions.controls(json("[{'action':'move_to','client':'paired'}]")));
        assertFalse(ClientActions.controls(json(
                "[{'action':'screenshot','client':'6f0f'},{'action':'jump','bot':'Tester1'}]")));
        assertFalse(ClientActions.controls(json("{}")));
    }

    private static String refusal(org.junit.jupiter.api.function.Executable call) {
        return assertThrows(IllegalArgumentException.class, call).getMessage();
    }

    private static List<ActStep> typed(String line) {
        return List.of(press("key.chat", PLAYING), press("key.keyboard.end", null),
                new ActStep.Press("key.keyboard.home", 1, List.of("shift"), null, null),
                new ActStep.Text(line), closing("key.keyboard.enter"));
    }

    private static List<ActStep> breaking(int ticks) {
        return List.of(new ActStep.LookBlock("0 151 2", null), new ActStep.Press("key.attack",
                ticks, List.of(), "broken", ActExpect.ofBlock("0 151 2", null)));
    }

    private static List<ActStep> sneaking(ActStep look, ActStep press) {
        return List.of(new ActStep.Down("key.sneak"), new ActStep.Wait(2), look, press,
                new ActStep.Up("key.sneak"));
    }

    private static ActStep closing(String key) {
        return new ActStep.Press(key, 5, List.of(), "closed", ANY_SCREEN);
    }

    private static ActStep press(String key, ActExpect expect) {
        return new ActStep.Press(key, 1, List.of(), null, expect);
    }

    private static ActStep slot(String key, String... modifiers) {
        return new ActStep.Slot(13, key, List.of(modifiers));
    }

    private static JsonNode array(String... steps) {
        return json("[" + String.join(",", steps) + "]");
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text.replace('\'', '"'));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(text, e);
        }
    }
}
