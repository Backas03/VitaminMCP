package moe.vitamin.minecraft.mcp.client.game;

import java.util.ArrayList;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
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
    private static final ClientState.Hud HIDDEN = new ClientState.Hud(List.of(), null, null, null, null);

    private HudReader() {
    }

    static ClientState.Hud read(Minecraft minecraft) {
        if (minecraft.options.hideGui || GameWindow.loadingTerrain(minecraft.screen)) {
            return HIDDEN;
        }
        return read(minecraft.gui, minecraft.getWindow().getGuiScaledHeight(),
                minecraft.level.getScoreboard(), minecraft.player.getScoreboardName());
    }

    static ClientState.Hud read(Gui gui, int height, Scoreboard scoreboard, String player) {
        HudAccessor hud = (HudAccessor) gui;
        boolean title = hud.vitaminmcp$title() != null && hud.vitaminmcp$titleTime() > 0;
        return new ClientState.Hud(
                bossBars(gui, height),
                hud.vitaminmcp$actionBarTime() > 0 ? shown(hud.vitaminmcp$actionBar()) : null,
                title ? shown(hud.vitaminmcp$title()) : null,
                title ? shown(hud.vitaminmcp$subtitle()) : null,
                sidebar(scoreboard, player));
    }

    private static String shown(Component text) {
        String line = text == null ? "" : PlainText.line(text.getString());
        return line.isEmpty() ? null : line;
    }

    private static List<ClientState.BossBar> bossBars(Gui gui, int height) {
        List<ClientState.BossBar> bars = new ArrayList<>();
        int y = FIRST_BOSS_BAR;
        for (LerpingBossEvent bar : ((BossBarsAccessor) gui.getBossOverlay()).vitaminmcp$bars().values()) {
            bars.add(new ClientState.BossBar(PlainText.line(bar.getName().getString()), bar.getProgress()));
            y += BOSS_BAR_HEIGHT;
            if (y >= height / 3) {
                break;
            }
        }
        return bars;
    }

    private static ClientState.Sidebar sidebar(Scoreboard scoreboard, String player) {
        PlayerTeam team = scoreboard.getPlayersTeam(player);
        DisplaySlot teamSlot = team == null ? null : DisplaySlot.teamColorToSlot(team.getColor());
        Objective ofTeam = teamSlot == null ? null : scoreboard.getDisplayObjective(teamSlot);
        Objective shown = ofTeam != null ? ofTeam : scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (shown == null) {
            return null;
        }
        NumberFormat numbers = shown.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);
        return new ClientState.Sidebar(
                PlainText.line(shown.getDisplayName().getString()),
                scoreboard.listPlayerScores(shown).stream()
                        .filter(score -> !score.isHidden())
                        .sorted(HudAccessor.vitaminmcp$scoreOrder())
                        .limit(MOST_SIDEBAR_LINES)
                        .map(score -> new ClientState.Line(
                                PlainText.line(PlayerTeam.formatNameForTeam(
                                        scoreboard.getPlayersTeam(score.owner()), score.ownerName()).getString()),
                                PlainText.line(score.formatValue(numbers).getString())))
                        .toList());
    }
}
