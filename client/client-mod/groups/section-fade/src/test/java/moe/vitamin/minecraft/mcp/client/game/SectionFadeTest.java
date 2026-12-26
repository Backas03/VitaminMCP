package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.util.Util;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SectionFadeTest {

    private static final long HOUR = 3_600_000;

    private final ObjectArrayList<SectionRenderDispatcher.RenderSection> visible = new ObjectArrayList<>();
    private LevelRenderer level;

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
    }

    @BeforeEach
    void showNothing() throws ReflectiveOperationException {
        level = GameObjects.withoutConstructor(LevelRenderer.class);
        GameObjects.set(level, "visibleSections", visible);
    }

    @Test
    void waitsForEverySectionOnScreenToBeFullyVisible() throws ReflectiveOperationException {
        assertTrue(SectionFade.over(level));
        visible.add(uploaded(Util.getMillis() - 2 * HOUR));
        assertTrue(SectionFade.over(level));
        visible.add(uploaded(Util.getMillis()));
        assertFalse(SectionFade.over(level));
        GameObjects.set(visible.getLast(), "uploadedTime", Util.getMillis() - 2 * HOUR);
        assertTrue(SectionFade.over(level));
    }

    @Test
    void doesNotWaitForASectionThatShowsAtOnceOrHasNothingToShow() throws ReflectiveOperationException {
        SectionRenderDispatcher.RenderSection near = uploaded(Util.getMillis());
        near.setFadeDuration(0);
        visible.add(near);
        SectionRenderDispatcher.RenderSection empty = uploaded(0);
        empty.setFadeDuration(750);
        visible.add(empty);
        assertTrue(SectionFade.over(level));
    }

    private static SectionRenderDispatcher.RenderSection uploaded(long time) throws ReflectiveOperationException {
        SectionRenderDispatcher.RenderSection section =
                GameObjects.withoutConstructor(SectionRenderDispatcher.RenderSection.class);
        section.setFadeDuration(HOUR);
        GameObjects.set(section, "uploadedTime", time);
        return section;
    }
}
