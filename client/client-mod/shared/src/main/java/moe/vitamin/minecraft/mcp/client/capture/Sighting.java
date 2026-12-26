package moe.vitamin.minecraft.mcp.client.capture;

import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;

public record Sighting(GameState state, Place place, boolean synced, long waitedMillis) {

    boolean play() {
        return place.phase() == ClientPhase.PLAY;
    }

    public String syncSkipped() {
        return synced ? null : play() ? Screenshot.SKIPPED_NO_REPLY : Screenshot.SKIPPED_NOT_IN_PLAY;
    }
}
