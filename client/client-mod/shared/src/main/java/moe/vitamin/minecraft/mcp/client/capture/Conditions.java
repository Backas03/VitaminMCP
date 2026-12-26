package moe.vitamin.minecraft.mcp.client.capture;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.PackStatus;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;

public final class Conditions {

    private Conditions() {
    }

    public static Check packsLoaded(List<PackStatus> packs, boolean reloading) {
        Set<String> waitingFor = new LinkedHashSet<>();
        if (packs.isEmpty()) {
            waitingFor.add(WaitReply.WAITING_PACK);
        }
        for (PackStatus pack : packs) {
            switch (pack) {
                case WAITING -> waitingFor.add(WaitReply.WAITING_PACK_PROMPT);
                case ACCEPTED -> waitingFor.add(WaitReply.WAITING_PACK_DOWNLOAD);
                case DOWNLOADED -> waitingFor.add(Screenshot.WAITING_RESOURCE_RELOAD);
                case SUCCESSFULLY_LOADED -> { }
                default -> waitingFor.add(WaitReply.packFailed(pack));
            }
        }
        if (reloading) {
            waitingFor.add(Screenshot.WAITING_RESOURCE_RELOAD);
        }
        boolean over = !reloading && packs.stream().allMatch(PackStatus::finished);
        return new Check(List.copyOf(waitingFor), over && packs.stream().anyMatch(PackStatus::failed));
    }

    public static Check screenOpen(String title, boolean loadingTerrain, ClientPhase phase, String wanted) {
        boolean open = title != null && (wanted == null
                ? phase == ClientPhase.PLAY && !loadingTerrain
                : title.contains(wanted) || PlainText.visible(title).contains(wanted));
        return new Check(open ? List.of() : List.of(WaitReply.WAITING_SCREEN), false);
    }
}
