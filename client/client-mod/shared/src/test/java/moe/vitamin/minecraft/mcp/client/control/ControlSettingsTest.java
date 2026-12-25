package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ControlSettingsTest {

    @Test
    void refusesToStartWithoutAToken() {
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> ControlSettings.from(Map.of(ControlSettings.OUT, "shots")::get));
        assertTrue(missing.getMessage().contains("vitaminmcp.client.token"));
        assertThrows(IllegalArgumentException.class, () -> ControlSettings.from(
                Map.of(ControlSettings.OUT, "shots", ControlSettings.TOKEN, "  ")::get));
    }

    @Test
    void usesTheAgreedPortUnlessToldOtherwise() {
        Map<String, String> properties = Map.of(ControlSettings.OUT, "shots", ControlSettings.TOKEN, "secret");
        ControlSettings settings = ControlSettings.from(properties::get);
        assertEquals(25596, settings.port());
        assertTrue(settings.out().isAbsolute());
    }
}
