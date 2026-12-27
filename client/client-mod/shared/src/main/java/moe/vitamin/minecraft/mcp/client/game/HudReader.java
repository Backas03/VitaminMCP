package moe.vitamin.minecraft.mcp.client.game;

import java.util.ArrayList;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.mixin.BossBarsAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.HudAccessor;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

final class HudReader {

    private static final int FIRST_BOSS_BAR = 12;
    private static final int BOSS_BAR_HEIGHT = 19;
    private static final int MOST_SIDEBAR_LINES = 15;
    private static final ClientState.Hud HIDDEN = new ClientState.Hud(List.of(), null, null, null, null, false);

    private HudReader() {
    }

    static ClientState.Hud read(Minecraft minecraft, boolean[] cut) {
        if (minecraft.options.hideGui || GameWindow.loadingTerrain(minecraft.screen)) {
            return HIDDEN;
        }
        return read(minecraft.gui, minecraft.getWindow().getGuiScaledHeight(),
                minecraft.level.getScoreboard(), minecraft.player.getScoreboardName(), cut);
    }

    static ClientState.Hud read(Gui gui, int height, Scoreboard scoreboard, String player, boolean[] cut) {
        HudAccessor hud = (HudAccessor) gui;
        boolean title = hud.vitaminmcp$title() != null && hud.vitaminmcp$titleTime() > 0;
        return new ClientState.Hud(
                bossBars(gui, height, cut),
                hud.vitaminmcp$actionBarTime() > 0 ? shown(hud.vitaminmcp$actionBar(), cut) : null,
                title ? shown(hud.vitaminmcp$title(), cut) : null,
                title ? shown(hud.vitaminmcp$subtitle(), cut) : null,
                sidebar(scoreboard, player, cut), false);
    }

    private static String shown(Component text, boolean[] cut) {
        String line = text == null ? "" : ScreenReader.line(text, cut);
        return line.isEmpty() ? null : line;
    }

    private static List<ClientState.BossBar> bossBars(Gui gui, int height, boolean[] cut) {
        List<ClientState.BossBar> bars = new ArrayList<>();
        int y = FIRST_BOSS_BAR;
        for (LerpingBossEvent bar : ((BossBarsAccessor) gui.getBossOverlay()).vitaminmcp$bars().values()) {
            bars.add(new ClientState.BossBar(ScreenReader.line(bar.getName(), cut), bar.getProgress()));
            y += BOSS_BAR_HEIGHT;
            if (y >= height / 3) {
                break;
            }
        }
        return bars;
    }

    private static ClientState.Sidebar sidebar(Scoreboard scoreboard, String player, boolean[] cut) {
        PlayerTeam team = scoreboard.getPlayersTeam(player);
        DisplaySlot teamSlot = team == null ? null : DisplaySlot.teamColorToSlot(team.getColor());
        Objective ofTeam = teamSlot == null ? null : scoreboard.getDisplayObjective(teamSlot);
        Objective shown = ofTeam != null ? ofTeam : scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (shown == null) {
            return null;
        }
        NumberFormat numbers = shown.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);
        return new ClientState.Sidebar(
                ScreenReader.line(shown.getDisplayName(), cut),
                scoreboard.listPlayerScores(shown).stream()
                        .filter(score -> !score.isHidden())
                        .sorted(HudAccessor.vitaminmcp$scoreOrder())
                        .limit(MOST_SIDEBAR_LINES)
                        .map(score -> new ClientState.Line(
                                ScreenReader.line(PlayerTeam.formatNameForTeam(
                                        scoreboard.getPlayersTeam(score.owner()), score.ownerName()), cut),
                                ScreenReader.line(score.formatValue(numbers), cut)))
                        .toList());
    }
}
