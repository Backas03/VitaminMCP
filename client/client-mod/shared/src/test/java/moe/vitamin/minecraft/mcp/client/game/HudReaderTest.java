package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import moe.vitamin.minecraft.mcp.client.mixin.BossBarsAccessor;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.BlankFormat;
import net.minecraft.network.chat.numbers.FixedFormat;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.BossEvent;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ScoreAccess;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HudReaderTest {

    private static final String PLAYER = "Player_1";
    private static final int HEIGHT = 240;

    private final Scoreboard scoreboard = new Scoreboard();
    private final BossHealthOverlay bossBars = new BossHealthOverlay(null);

    private Gui gui;

    @BeforeAll
    static void loadTheGame() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void drawNothing() throws ReflectiveOperationException {
        gui = GameObjects.withoutConstructor(Gui.class);
        GameObjects.set(gui, "bossOverlay", bossBars);
    }

    @Test
    void anEmptyScreenShowsNothing() {
        assertEquals(new ClientState.Hud(List.of(), null, null, null, null, false), read());
    }

    @Test
    void readsTheLinesThatAreStillShown() throws ReflectiveOperationException {
        GameObjects.set(gui, "overlayMessageString", Component.literal("\u00a7aHealth 20/20"));
        GameObjects.set(gui, "title", Component.literal("Round 1"));
        GameObjects.set(gui, "subtitle", Component.literal("Go"));
        assertNull(read().actionBar());
        assertNull(read().title());
        assertNull(read().subtitle());

        GameObjects.set(gui, "overlayMessageTime", 1);
        GameObjects.set(gui, "titleTime", 1);
        ClientState.Hud hud = read();
        assertEquals("Health 20/20", hud.actionBar());
        assertEquals("Round 1", hud.title());
        assertEquals("Go", hud.subtitle());
    }

    @Test
    void readsOnlyTheStartOfALongText() throws ReflectiveOperationException {
        String shown = "a".repeat(200);
        assertEquals(new ClientState.Hud(List.of(new ClientState.BossBar(shown, 0.5F)), shown, shown, shown,
                new ClientState.Sidebar(shown, List.of(new ClientState.Line(shown, shown))), true),
                readWithEveryTextBeing(GameObjects.longText()));
    }

    @Test
    void doesNotReadATextThatGrowsWithoutEnd() throws ReflectiveOperationException {
        assertEquals(new ClientState.Hud(List.of(new ClientState.BossBar("", 0.5F)), null, null, null,
                new ClientState.Sidebar("", List.of(new ClientState.Line("", ""))), true),
                readWithEveryTextBeing(GameObjects.endlessText()));
    }

    @Test
    void saysWhenALineIsShorterThanTheGameShowsIt() throws ReflectiveOperationException {
        String fits = "\u00a7a\u00a7l" + "a".repeat(200);
        assertFalse(readWithEveryTextBeing(Component.literal(fits)).truncated());
        for (String field : List.of("overlayMessageString", "title", "subtitle")) {
            GameObjects.set(gui, field, Component.literal(fits + "b"));
            assertTrue(read().truncated(), field);
            GameObjects.set(gui, field, Component.literal(fits));
            assertFalse(read().truncated(), field);
        }
        Objective stats = scoreboard.getObjective("stats");
        ScoreAccess line = score(stats, "line", 1);
        for (Consumer<Component> place : List.<Consumer<Component>>of(
                text -> ((BossBarsAccessor) bossBars).vitaminmcp$bars().values().iterator().next().setName(text),
                stats::setDisplayName, line::display, text -> line.numberFormatOverride(new FixedFormat(text)))) {
            place.accept(Component.literal(fits + "b"));
            assertTrue(read().truncated());
            place.accept(Component.literal(fits));
            assertFalse(read().truncated());
        }
        GameObjects.set(gui, "titleTime", 0);
        GameObjects.set(gui, "title", Component.literal(fits + "b"));
        assertFalse(read().truncated());
    }

    @Test
    void saysWhenThereAreMoreBossBarsThanItSends() {
        addBossBars(ClientState.MOST_BOSS_BARS);
        ClientState.Hud all = HudReader.read(gui, 2_160, scoreboard, PLAYER);
        assertEquals(ClientState.MOST_BOSS_BARS, all.bossBars().size());
        assertFalse(all.truncated());

        addBossBars(ClientState.MOST_BOSS_BARS + 1);
        ClientState.Hud cut = HudReader.read(gui, 2_160, scoreboard, PLAYER);
        assertEquals(all.bossBars(), cut.bossBars());
        assertTrue(cut.truncated());
    }

    private void addBossBars(int count) {
        Map<UUID, LerpingBossEvent> bars = ((BossBarsAccessor) bossBars).vitaminmcp$bars();
        for (int i = 0; i < count; i++) {
            UUID id = new UUID(0, i);
            bars.put(id, new LerpingBossEvent(id, Component.literal("Boss " + i), 0.5F,
                    BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS, false, false, false));
        }
    }

    private ClientState.Hud readWithEveryTextBeing(Component text) throws ReflectiveOperationException {
        GameObjects.set(gui, "overlayMessageString", text);
        GameObjects.set(gui, "overlayMessageTime", 1);
        GameObjects.set(gui, "title", text);
        GameObjects.set(gui, "subtitle", text);
        GameObjects.set(gui, "titleTime", 1);
        UUID id = new UUID(0, 1);
        ((BossBarsAccessor) bossBars).vitaminmcp$bars().put(id, new LerpingBossEvent(id, text, 0.5F,
                BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS, false, false, false));
        Objective stats = scoreboard.addObjective("stats", ObjectiveCriteria.DUMMY, text,
                ObjectiveCriteria.RenderType.INTEGER, false, null);
        scoreboard.setDisplayObjective(DisplaySlot.SIDEBAR, stats);
        ScoreAccess line = score(stats, "line", 1);
        line.display(text);
        line.numberFormatOverride(new FixedFormat(text));
        return assertTimeoutPreemptively(Duration.ofSeconds(20), this::read);
    }

    @Test
    void readsOnlyTheBossBarsThatFit() {
        addBossBars(6);
        ClientState.Hud hud = read();
        assertFalse(hud.truncated());
        assertEquals(List.of(new ClientState.BossBar("Boss 0", 0.5F), new ClientState.BossBar("Boss 1", 0.5F),
                new ClientState.BossBar("Boss 2", 0.5F), new ClientState.BossBar("Boss 3", 0.5F)), hud.bossBars());
    }

    @Test
    void readsTheSidebarInTheOrderItIsDrawn() {
        Objective stats = objective("stats", "\u00a7eStats");
        scoreboard.setDisplayObjective(DisplaySlot.SIDEBAR, stats);
        score(stats, "Coins", 12);
        score(stats, "Rank", 30);
        score(stats, "#hidden", 40);
        score(stats, "line", 1).display(Component.literal("Level 3"));
        score(stats, "blank", 0).numberFormatOverride(BlankFormat.INSTANCE);
        assertEquals(new ClientState.Sidebar("Stats", List.of(
                new ClientState.Line("Rank", "30"),
                new ClientState.Line("Coins", "12"),
                new ClientState.Line("Level 3", "1"),
                new ClientState.Line("blank", ""))), read().sidebar());
    }

    @Test
    void showsAtMostFifteenSidebarLines() {
        Objective stats = objective("stats", "Stats");
        scoreboard.setDisplayObjective(DisplaySlot.SIDEBAR, stats);
        List<ClientState.Line> expected = new ArrayList<>();
        for (int i = 20; i > 0; i--) {
            score(stats, "line" + i, i);
            if (expected.size() < 15) {
                expected.add(new ClientState.Line("line" + i, Integer.toString(i)));
            }
        }
        assertEquals(expected, read().sidebar().lines());
        assertFalse(read().truncated());
    }

    private ClientState.Hud read() {
        return HudReader.read(gui, HEIGHT, scoreboard, PLAYER);
    }

    private Objective objective(String name, String title) {
        return scoreboard.addObjective(name, ObjectiveCriteria.DUMMY, Component.literal(title),
                ObjectiveCriteria.RenderType.INTEGER, false, null);
    }

    private ScoreAccess score(Objective objective, String line, int value) {
        ScoreAccess score = scoreboard.getOrCreatePlayerScore(ScoreHolder.forNameOnly(line), objective);
        score.set(value);
        return score;
    }
}
