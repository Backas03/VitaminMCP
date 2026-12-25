package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

public final class Crosshair {

    private Crosshair() {
    }

    public static String block() {
        if (Minecraft.getInstance().hitResult instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos block = hit.getBlockPos();
            return block.getX() + " " + block.getY() + " " + block.getZ();
        }
        return null;
    }
}
