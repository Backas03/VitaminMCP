package moe.vitamin.minecraft.mcp.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ScaleTest {

    @Test
    void turnsPixelsOfThePictureIntoPlacesInTheWindow() {
        assertEquals(640.5, Scale.convert(640.5, 1280, 1280));
        assertEquals(427, Scale.convert(640.5, 1920, 1280));
        assertEquals(320.25, Scale.convert(640.5, 2560, 1280));
        assertEquals(0, Scale.convert(0, 1920, 1280));
        assertEquals(1280, Scale.convert(1920, 1920, 1280));
    }

    @Test
    void turnsPlacesOnTheGameScreenIntoPlacesInTheWindow() {
        assertEquals(640, Scale.convert(213.5, 427, 1280));
    }
}
