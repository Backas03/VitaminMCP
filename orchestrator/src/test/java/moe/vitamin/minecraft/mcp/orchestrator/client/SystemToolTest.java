package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SystemToolTest {

    private static final String GROUPS = """
            "Everyone","Well-known group","S-1-1-0","Mandatory group, Enabled by default, Enabled group"
            "BUILTIN\\Users","Alias","S-1-5-32-545","Mandatory group, Enabled by default, Enabled group"
            """;

    private static String level(String name, String id) {
        return GROUPS + "\"Mandatory Label\\" + name + "\",\"Label\",\"" + id + "\",\"\"\r\n";
    }

    @Test
    void onlyTheMediumLevelsAreOrdinary() {
        assertTrue(SystemTool.isMedium(level("Medium Mandatory Level", "S-1-16-8192")));
        assertTrue(SystemTool.isMedium(level("Medium Plus Mandatory Level", "S-1-16-8448")));
        assertTrue(SystemTool.isMedium(level("보통 필수 수준", "S-1-16-8192")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"S-1-16-0", "S-1-16-4096", "S-1-16-12288", "S-1-16-16384", "S-1-16-20480", "S-1-16-81920",
        "S-1-16-", "S-1-16-8192-1", "S-1-5-8192", "", "S-1-16-8192\",\"S-1-16-12288"})
    void everyOtherLevelIsRefused(String id) {
        assertFalse(SystemTool.isMedium(level("Some Level", id)));
    }

    @Test
    void anAnswerWithoutALevelIsRefused() {
        assertFalse(SystemTool.isMedium(GROUPS));
        assertFalse(SystemTool.isMedium(""));
    }

    @Test
    void onUnixOnlyAKnownUserOtherThanRootIsOrdinary() {
        assertTrue(SystemTool.isOrdinaryUser("1000\n"));
        for (String id : new String[] {"0\n", "", "root", "-1", "0501", "id: no such user"}) {
            assertFalse(SystemTool.isOrdinaryUser(id), id);
        }
    }

    @Test
    void onlyTheNameOfAVolumeIsAVolume() {
        assertTrue(SystemTool.isVolume("\\\\?\\Volume{4460cadc-6ebe-4c7a-b391-eb419a2440ee}\\"));
        for (String other : new String[] {"", "지정된 파일을 찾을 수 없습니다.", "The system cannot find the file specified.",
            "C:\\", "\\\\server\\share\\", "\\\\?\\Volume{}\\", "\\\\?\\UNC\\server\\share\\",
            "\\\\?\\Volume{4460cadc-6ebe-4c7a-b391-eb419a2440ee}\\\nand more"}) {
            assertFalse(SystemTool.isVolume(other), other);
        }
    }

    @Test
    void thisSystemAnswers() {
        assertDoesNotThrow(SystemTool::hasOrdinaryRights);
    }

    @Test
    void aProcessStartedLaterNeverStartedBefore() throws IOException, InterruptedException {
        Instant asked = SystemTool.startOfAProcessNow();
        Process later = new ProcessBuilder(SystemTool.path("sort")).start();
        try {
            Instant started = later.info().startInstant().orElseThrow();
            assertFalse(started.isBefore(asked), started + " is before " + asked);
            assertTrue(Duration.between(asked, started).compareTo(Duration.ofSeconds(10)) < 0);
        } finally {
            later.destroyForcibly();
            assertEquals(true, later.waitFor(10, TimeUnit.SECONDS));
        }
    }
}
