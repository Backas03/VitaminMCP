package moe.vitamin.minecraft.mcp.client.game;

import java.util.Locale;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

public final class Crosshair {

    private Crosshair() {
    }

    public static String block() {
        return Minecraft.getInstance().hitResult instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK ? text(hit.getBlockPos()) : null;
    }

    static ActTarget now() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return null;
        }
        CrosshairPick.now();
        return target(minecraft.hitResult);
    }

    static ActTarget target(HitResult hit) {
        if (hit instanceof EntityHitResult entity) {
            return new ActTarget(null, null, entity.getEntity().getStringUUID(), type(entity.getEntity()), null, null);
        }
        if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
            return new ActTarget(text(block.getBlockPos()), block.getDirection().getName(), null, null, null, null);
        }
        return null;
    }

    static void require(ActExpect expect, String entity) {
        ActTarget at = now();
        if (expect.block() != null) {
            requireBlock(expect, at);
        } else if (at == null || !entity.equals(at.entity())) {
            throw mismatch("Expected entity " + entity + ", but " + whyNot(entity, at));
        }
    }

    private static void requireBlock(ActExpect expect, ActTarget at) {
        BlockPos wanted = position(expect.block());
        if (at != null && text(wanted).equals(at.block())) {
            if (expect.face() == null || expect.face().equals(at.face())) {
                return;
            }
            throw mismatch("Expected the " + expect.face() + " face of block " + expect.block()
                    + ", but the crosshair is on its " + at.face() + " face.");
        }
        LocalPlayer player = Minecraft.getInstance().player;
        throw mismatch("Expected block " + expect.block() + ", but "
                + tooFar(player, new AABB(wanted), player.blockInteractionRange(), at));
    }

    private static String whyNot(String entity, ActTarget at) {
        Minecraft minecraft = Minecraft.getInstance();
        for (Entity seen : minecraft.level.entitiesForRendering()) {
            if (seen.getStringUUID().equals(entity)) {
                return tooFar(minecraft.player, seen.getBoundingBox(), minecraft.player.entityInteractionRange(), at);
            }
        }
        return "the game does not see it any more.";
    }

    private static String tooFar(LocalPlayer player, AABB box, double reach, ActTarget at) {
        double distance = Math.sqrt(box.distanceToSqr(player.getEyePosition()));
        return distance > reach
                ? String.format(Locale.ROOT, "it is %.1f blocks away and the reach is %.1f.", distance, reach)
                : describe(at) + ".";
    }

    static String describe(ActTarget at) {
        if (at == null) {
            return "the crosshair points at nothing within reach";
        }
        return at.block() != null
                ? "the crosshair is on block " + at.block()
                : "the crosshair is on " + at.entityType() + " " + at.entity();
    }

    static String type(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }

    static BlockPos position(String block) {
        String[] at = block.split(" ");
        return new BlockPos(Integer.parseInt(at[0]), Integer.parseInt(at[1]), Integer.parseInt(at[2]));
    }

    static String text(BlockPos block) {
        return block.getX() + " " + block.getY() + " " + block.getZ();
    }

    static Refusal mismatch(String message) {
        return new Refusal(ClientError.TARGET_MISMATCH, message);
    }
}
