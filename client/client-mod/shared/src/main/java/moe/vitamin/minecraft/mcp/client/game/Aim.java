package moe.vitamin.minecraft.mcp.client.game;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import moe.vitamin.minecraft.mcp.client.mixin.SentLookAccessor;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

final class Aim {

    private static final double MOUSE_DEGREES = 0.15;
    private static final double[] SPREAD = {0.5, 0.25, 0.75, 0.05, 0.95};
    private static final int MOST_TRIES = 400;

    private Aim() {
    }

    static void at(Vec3 point) {
        turn(rotation(player().getEyePosition(), point));
    }

    static void atBlock(String block, String face) {
        LocalPlayer player = player();
        BlockPos position = Crosshair.position(block);
        BlockState state = Worlds.state(position);
        VoxelShape shape = state.getShape(player.level(), position, CollisionContext.of(player));
        List<AABB> boxes = shape.isEmpty()
                ? List.of(new AABB(position))
                : shape.toAabbs().stream().map(box -> box.move(position)).toList();
        Vec3 middle = shape.isEmpty()
                ? Vec3.atCenterOf(position)
                : shape.bounds().move(position).getCenter();
        Vec3 found = first(points(player.getEyePosition(), boxes, face), at -> at.block() != null
                && at.block().equals(Crosshair.text(position)) && (face == null || face.equals(at.face())));
        at(found == null ? middle : found);
    }

    static String atEntity(Vec3 point, double radius, String type) {
        LocalPlayer player = player();
        Entity nearest = player.level().getEntities(player, new AABB(point, point).inflate(radius)).stream()
                .filter(entity -> entity.position().distanceToSqr(point) <= radius * radius)
                .filter(entity -> type == null || type.equals(Crosshair.type(entity)))
                .min(Comparator.comparingDouble(entity -> entity.position().distanceToSqr(point)))
                .orElseThrow(() -> Crosshair.mismatch("There is no " + (type == null ? "entity" : type)
                        + " other than the player within " + radius + " blocks of that point."));
        String uuid = nearest.getStringUUID();
        AABB box = nearest.getBoundingBox();
        Vec3 found = first(points(player.getEyePosition(), List.of(box), null), at -> uuid.equals(at.entity()));
        at(found == null ? box.getCenter() : found);
        return uuid;
    }

    static boolean sent() {
        LocalPlayer player = player();
        SentLookAccessor sent = (SentLookAccessor) player;
        return player.isPassenger()
                || sent.vitaminmcp$sentYaw() == player.getYRot() && sent.vitaminmcp$sentPitch() == player.getXRot();
    }

    static float[] rotation(Vec3 eye, Vec3 point) {
        double x = point.x - eye.x;
        double y = point.y - eye.y;
        double z = point.z - eye.z;
        double flat = Math.sqrt(x * x + z * z);
        return new float[] {
            (float) (Math.toDegrees(Math.atan2(z, x)) - 90), (float) -Math.toDegrees(Math.atan2(y, flat))};
    }

    static List<Vec3> points(Vec3 eye, List<AABB> boxes, String face) {
        List<Vec3> points = new ArrayList<>();
        for (double across : SPREAD) {
            for (double along : SPREAD) {
                for (AABB box : boxes) {
                    for (Direction side : Direction.values()) {
                        if ((face == null || face.equals(side.getName())) && faces(eye, box, side)) {
                            points.add(on(box, side, across, along));
                        }
                    }
                }
            }
        }
        return points;
    }

    private static boolean faces(Vec3 eye, AABB box, Direction side) {
        return switch (side) {
            case DOWN -> eye.y < box.minY;
            case UP -> eye.y > box.maxY;
            case NORTH -> eye.z < box.minZ;
            case SOUTH -> eye.z > box.maxZ;
            case WEST -> eye.x < box.minX;
            case EAST -> eye.x > box.maxX;
        };
    }

    private static Vec3 on(AABB box, Direction side, double across, double along) {
        return switch (side) {
            case DOWN, UP -> new Vec3(Mth.lerp(across, box.minX, box.maxX),
                    side == Direction.UP ? box.maxY : box.minY, Mth.lerp(along, box.minZ, box.maxZ));
            case NORTH, SOUTH -> new Vec3(Mth.lerp(across, box.minX, box.maxX),
                    Mth.lerp(along, box.minY, box.maxY), side == Direction.SOUTH ? box.maxZ : box.minZ);
            case WEST, EAST -> new Vec3(side == Direction.EAST ? box.maxX : box.minX,
                    Mth.lerp(along, box.minY, box.maxY), Mth.lerp(across, box.minZ, box.maxZ));
        };
    }

    private static Vec3 first(List<Vec3> points, Predicate<ActTarget> wanted) {
        LocalPlayer player = player();
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        float head = player.yHeadRot;
        try {
            for (Vec3 point : points.subList(0, Math.min(points.size(), MOST_TRIES))) {
                float[] rotation = rotation(player.getEyePosition(), point);
                player.setYRot(rotation[0]);
                player.setXRot(rotation[1]);
                player.yHeadRot = rotation[0];
                ActTarget at = Crosshair.now();
                if (at != null && wanted.test(at)) {
                    return point;
                }
            }
            return null;
        } finally {
            player.setYRot(yaw);
            player.setXRot(pitch);
            player.yHeadRot = head;
        }
    }

    private static void turn(float[] rotation) {
        LocalPlayer player = player();
        player.turn(Mth.wrapDegrees(rotation[0] - player.getYRot()) / MOUSE_DEGREES,
                (rotation[1] - player.getXRot()) / MOUSE_DEGREES);
        player.yHeadRot = player.getYRot();
    }

    private static LocalPlayer player() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            throw Crosshair.mismatch("The player is not in a world, so there is nothing to look at.");
        }
        if (minecraft.getCameraEntity() != minecraft.player) {
            throw Crosshair.mismatch("The player is watching through another entity, so it cannot look around.");
        }
        return minecraft.player;
    }
}
