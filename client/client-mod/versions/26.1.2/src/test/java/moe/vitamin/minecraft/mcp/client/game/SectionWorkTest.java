package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.UberGpuBuffer;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import java.lang.reflect.Constructor;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompileTaskDynamicQueue;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SectionWorkTest {

    private final CompileTaskDynamicQueue queue = new CompileTaskDynamicQueue();
    private final Map<ChunkSectionLayer, Object> layers = new HashMap<>();

    private SectionRenderDispatcher sections;

    @BeforeEach
    void openAWorld() throws ReflectiveOperationException {
        sections = GameObjects.withoutConstructor(SectionRenderDispatcher.class);
        GameObjects.set(sections, "compileQueue", queue);
        GameObjects.set(sections, "copyLock", new ReentrantLock());
        GameObjects.set(sections, "chunkUberBuffers", layers);
    }

    @Test
    void theGameForgetsACancelledTaskByItself() {
        Task task = new Task(sections.new RenderSection(0, 0));
        queue.add(task);
        assertFalse(SectionWork.allCompiled(sections));
        task.cancel();
        assertNull(queue.poll(Vec3.ZERO));
        assertEquals(0, queue.size());
        assertTrue(SectionWork.allCompiled(sections));
    }

    @Test
    void aSectionThatIsNotUploadedYetIsWaitedForThoughTheGameSaysItIsDone() throws ReflectiveOperationException {
        UberGpuBuffer<Object> solid = buffer();
        UberGpuBuffer<Object> water = buffer();
        UberGpuBuffer<Object> waterOrder = buffer();
        layers.put(ChunkSectionLayer.SOLID, layer(solid, null));
        layers.put(ChunkSectionLayer.TRANSLUCENT, layer(water, waterOrder));
        assertTrue(SectionWork.allUploaded(sections));

        for (UberGpuBuffer<Object> buffer : List.of(solid, water, waterOrder)) {
            assertTrue(buffer.addAllocation("section", null, ByteBuffer.allocateDirect(16)));
            assertTrue(sections.isQueueEmpty());
            assertFalse(SectionWork.allUploaded(sections));
            GameObjects.set(buffer, "stagedAllocations", new Object2ObjectOpenHashMap<>());
            assertTrue(SectionWork.allUploaded(sections));
        }
    }

    private static Object layer(UberGpuBuffer<?> vertices, UberGpuBuffer<?> indices)
            throws ReflectiveOperationException {
        Constructor<?> constructor = Class.forName(SectionRenderDispatcher.class.getName() + "$SectionUberBuffers")
                .getDeclaredConstructor(UberGpuBuffer.class, UberGpuBuffer.class);
        constructor.setAccessible(true);
        return constructor.newInstance(vertices, indices);
    }

    @SuppressWarnings("unchecked")
    private static UberGpuBuffer<Object> buffer() throws ReflectiveOperationException {
        Constructor<?> staging = Class.forName(
                        UberGpuBuffer.class.getName() + "$UberGpuBufferStagingBuffer$CPUStagingBuffer")
                .getDeclaredConstructors()[0];
        staging.setAccessible(true);
        UberGpuBuffer<Object> buffer = GameObjects.withoutConstructor(UberGpuBuffer.class);
        GameObjects.set(buffer, "stagingBuffer", staging.newInstance("test", null, 1024));
        GameObjects.set(buffer, "stagedAllocations", new Object2ObjectOpenHashMap<>());
        return buffer;
    }

    private static final class Task extends SectionRenderDispatcher.RenderSection.CompileTask {
        private Task(SectionRenderDispatcher.RenderSection section) {
            section.super(false);
        }

        @Override
        public SectionTaskResult doTask(SectionBufferBuilderPack buffers) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void cancel() {
            isCancelled.set(true);
        }

        @Override
        protected String name() {
            return "test";
        }
    }
}
