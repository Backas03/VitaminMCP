package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import moe.vitamin.minecraft.mcp.client.GameVersion;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.SectionBufferBuilderPool;
import net.minecraft.client.renderer.chunk.CompileTaskDynamicQueue;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SectionWorkTest {

    private final CompileTaskDynamicQueue queue = new CompileTaskDynamicQueue();
    private final Queue<Runnable> uploads = new ArrayDeque<>();

    private SectionRenderDispatcher sections;

    @BeforeEach
    void openAWorld() throws ReflectiveOperationException {
        sections = GameObjects.withoutConstructor(SectionRenderDispatcher.class);
        GameObjects.set(sections, "compileQueue", queue);
        GameObjects.set(sections, "toUpload", uploads);
        SectionBufferBuilderPool buffers = GameObjects.withoutConstructor(SectionBufferBuilderPool.class);
        GameObjects.set(buffers, "freeBuffers",
                new ArrayDeque<>(List.of(GameObjects.withoutConstructor(SectionBufferBuilderPack.class))));
        GameObjects.set(sections, "bufferPool", buffers);
    }

    @Test
    void aCancelledTaskTheGameStillCountsIsNotWaitedFor() throws ReflectiveOperationException {
        Task task = new Task(section(0));
        queue.add(task);
        if (!GameVersion.atLeast("1.21.6")) {
            GameObjects.set(sections, "toBatchCount", 1);
        }
        assertFalse(SectionWork.allCompiled(sections));
        task.cancel();
        assertTrue(SectionWork.allCompiled(sections));

        takeTheNextTask();
        assertNull(queue.poll(Vec3.ZERO));
        assertEquals(GameVersion.atLeast("1.21.11"), sections.isQueueEmpty());
        assertTrue(SectionWork.allCompiled(sections));
        assertTrue(SectionWork.allUploaded(sections));
    }

    @Test
    void aTaskBehindACancelledOneIsWaitedFor() throws ReflectiveOperationException {
        Task cancelled = new Task(section(0));
        Task waiting = new Task(section(1));
        queue.add(cancelled);
        queue.add(waiting);
        cancelled.cancel();
        assertFalse(SectionWork.allCompiled(sections));
        assertSame(waiting, queue.poll(Vec3.ZERO));
        assertTrue(SectionWork.allCompiled(sections));
    }

    @Test
    void aSectionThatIsNotUploadedYetIsWaitedFor() {
        uploads.add(() -> { });
        assertTrue(SectionWork.allCompiled(sections));
        assertFalse(SectionWork.allUploaded(sections));
        uploads.clear();
        assertTrue(SectionWork.allUploaded(sections));
    }

    private SectionRenderDispatcher.RenderSection section(int index) throws ReflectiveOperationException {
        if (GameVersion.atLeast("1.21.5")) {
            return sections.new RenderSection(index, index);
        }
        SectionRenderDispatcher.RenderSection withoutBuffers =
                GameObjects.withoutConstructor(SectionRenderDispatcher.RenderSection.class);
        GameObjects.set(withoutBuffers, "origin", new BlockPos.MutableBlockPos());
        return withoutBuffers;
    }

    private void takeTheNextTask() throws ReflectiveOperationException {
        Method next = SectionRenderDispatcher.class.getDeclaredMethod("runTask");
        next.setAccessible(true);
        next.invoke(sections);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static final class Task extends SectionRenderDispatcher.RenderSection.CompileTask {
        private Task(SectionRenderDispatcher.RenderSection section) {
            section.super(false);
        }

        @Override
        public CompletableFuture doTask(SectionBufferBuilderPack buffers) {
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
