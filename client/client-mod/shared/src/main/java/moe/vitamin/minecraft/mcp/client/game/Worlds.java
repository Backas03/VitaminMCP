package moe.vitamin.minecraft.mcp.client.game;

import moe.vitamin.minecraft.mcp.client.mixin.PredictedBlocksAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.PredictionsAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

final class Worlds {

    private Worlds() {
    }

    static BlockState state(BlockPos position) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) {
            throw Crosshair.mismatch(
                    "The game has not loaded the place of block " + Crosshair.text(position) + ".");
        }
        return level.getBlockState(position);
    }

    static boolean confirmed(BlockPos position) {
        PredictionsAccessor level = (PredictionsAccessor) Minecraft.getInstance().level;
        return !((PredictedBlocksAccessor) level.vitaminmcp$predictions()).vitaminmcp$unconfirmed()
                .containsKey(position.asLong());
    }
}
