package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class LaunchAddressTest {

    private static final UUID ID = UUID.fromString("6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11");

    @Test
    void carriesTheLaunchIdThroughALauncher() {
        assertEquals("6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11.vitaminmcp.invalid:1", LaunchAddress.of(ID));
        assertTrue(LaunchAddress.isOurs(LaunchAddress.of(ID)));
        assertEquals(Optional.of(ID), LaunchAddress.launchId(LaunchAddress.of(ID)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11.vitaminmcp.invalid",
        "6F0F3F0E-6F7B-4A3E-9A53-0C1F6A2F9D11.VitaminMCP.Invalid:1",
        " 6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11.vitaminmcp.invalid.:25565 "
    })
    void isReadInEveryWayAGameMayPassIt(String address) {
        assertTrue(LaunchAddress.isOurs(address));
        assertEquals(Optional.of(ID), LaunchAddress.launchId(address));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "vitaminmcp.invalid:1", ".vitaminmcp.invalid:1", "1-1-1-1-1.vitaminmcp.invalid:1", "x.y.vitaminmcp.invalid"
    })
    void aDamagedIdIsStillOursAndNamesNoLaunch(String address) {
        assertTrue(LaunchAddress.isOurs(address));
        assertEquals(Optional.empty(), LaunchAddress.launchId(address));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
        "", ":", "localhost:25565", "[::1]:25565", "play.example.org", "myvitaminmcp.invalid",
        "6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11.vitaminmcp.invalid.example.org"
    })
    void leavesTheServersOfAPersonAlone(String address) {
        assertFalse(LaunchAddress.isOurs(address));
        assertEquals(Optional.empty(), LaunchAddress.launchId(address));
    }
}
