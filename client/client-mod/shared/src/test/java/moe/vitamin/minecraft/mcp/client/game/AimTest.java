package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class AimTest {

    private static final Vec3 EYE = new Vec3(0.5, 1.62, -3);

    @Test
    void turnsTheWayTheGameCounts() {
        assertArrayEquals(new float[] {0, 0}, Aim.rotation(Vec3.ZERO, new Vec3(0, 0, 5)), 1.0E-4F);
        assertArrayEquals(new float[] {90, 0}, Aim.rotation(Vec3.ZERO, new Vec3(-5, 0, 0)), 1.0E-4F);
        assertArrayEquals(new float[] {-90, -45}, Aim.rotation(Vec3.ZERO, new Vec3(5, 5, 0)), 1.0E-4F);
        assertEquals(90, Aim.rotation(Vec3.ZERO, new Vec3(0, -5, 0))[1], 1.0E-4F);
    }

    @Test
    void aimsOnlyAtSidesThatCanBeSeenAndInsideTheShape() {
        AABB button = new AABB(0.3, 0, 0.3, 0.7, 0.1, 0.7);
        List<Vec3> points = Aim.points(EYE, List.of(button), null);
        assertEquals(2 * 25, points.size());
        assertEquals(new Vec3(0.5, 0.1, 0.5), points.getFirst());
        assertTrue(points.stream().allMatch(point -> button.inflate(1.0E-9).contains(point)));
        assertTrue(points.stream().allMatch(point -> point.y == button.maxY || point.z == button.minZ));

        assertTrue(Aim.points(EYE, List.of(button), "up").stream().allMatch(point -> point.y == button.maxY));
        assertEquals(List.of(), Aim.points(EYE, List.of(button), "down"));
        assertEquals(List.of(), Aim.points(new Vec3(0.5, 0.05, 0.5), List.of(button), null));
    }

    @Test
    void namesWhatTheCrosshairIsOn() {
        BlockPos block = new BlockPos(-3, -61, 2);
        assertEquals(new ActTarget("-3 -61 2", "up", null, null, null, null),
                Crosshair.target(new BlockHitResult(Vec3.ZERO, Direction.UP, block, false)));
        assertNull(Crosshair.target(BlockHitResult.miss(Vec3.ZERO, Direction.UP, block)));
        assertNull(Crosshair.target(null));
        assertEquals(block, Crosshair.position("-3 -61 2"));
    }
}
