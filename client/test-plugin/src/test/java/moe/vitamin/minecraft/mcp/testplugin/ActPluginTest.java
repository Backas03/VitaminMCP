package moe.vitamin.minecraft.mcp.testplugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ActPluginTest {

    private final List<String> lines = new ArrayList<>();
    private final List<List<FakeMenu.Item>> sent = new ArrayList<>();
    private final List<String> opened = new ArrayList<>();
    private final FakeMenu menu = new FakeMenu("MarkerClient", new FakeMenu.Wire() {
        @Override
        public void open(int id, String title) {
            opened.add(id + " " + title);
        }

        @Override
        public void fill(int id, int stateId, List<FakeMenu.Item> items) {
            sent.add(items);
        }
    }, new ActLog(lines::add));

    public static final class Legacy {
        public int getContainerId() {
            return 111;
        }

        public int getSlotNum() {
            return 13;
        }

        public int getButtonNum() {
            return 0;
        }

        public String getClickType() {
            return "PICKUP";
        }
    }

    public record Current(int containerId, short slotNum, byte buttonNum, String clickType) {
    }

    public record Renamed(int containerId, short slotNum, byte buttonNum, String containerInput) {
    }

    @Test
    void readsTheClickOfTheFirstSupportedVersion() {
        assertEquals(new PacketFields.Click(111, 13, 0, "PICKUP"), PacketFields.click(new Legacy()));
    }

    @Test
    void readsTheClickOfTheRecordVersions() {
        assertEquals(new PacketFields.Click(111, 13, 1, "QUICK_MOVE"),
                PacketFields.click(new Current(111, (short) 13, (byte) 1, "QUICK_MOVE")));
        assertEquals(new PacketFields.Click(111, 13, 1, "PICKUP"),
                PacketFields.click(new Renamed(111, (short) 13, (byte) 1, "PICKUP")));
    }

    @Test
    void saysWhichFieldAPacketLacks() {
        IllegalStateException failure =
                assertThrows(IllegalStateException.class, () -> PacketFields.click(new Object()));
        assertTrue(failure.getMessage().contains("containerId"), failure.getMessage());
    }

    @Test
    void opensWithOnlyTheThingToBuy() {
        menu.open();
        assertEquals(List.of("111 VitaminMCP Packet Shop"), opened);
        assertEquals(FakeMenu.Item.BUY, sent.getLast().get(FakeMenu.BUY));
        assertFalse(sent.getLast().contains(FakeMenu.Item.BOUGHT));
    }

    @Test
    void marksTheFirstRowAndLogsTheClickOnTheThingToBuy() {
        menu.open();
        menu.click(FakeMenu.BUY, 0, "PICKUP");
        assertEquals(List.of("vmcp-act packet-click MarkerClient slot=13 button=0 type=PICKUP"), lines);
        assertEquals(FakeMenu.Item.BOUGHT, sent.getLast().get(0));
        assertEquals(FakeMenu.Item.BOUGHT, sent.getLast().get(FakeMenu.MARKED - 1));
    }

    @Test
    void redrawsWithoutMarkingWhenAnotherSlotIsClicked() {
        menu.open();
        menu.click(4, 0, "PICKUP");
        assertEquals(2, sent.size());
        assertFalse(sent.getLast().contains(FakeMenu.Item.BOUGHT));
    }

    @Test
    void ownsItsContainerOnlyWhileItIsOpen() {
        assertFalse(menu.owns(FakeMenu.ID));
        menu.open();
        assertTrue(menu.owns(FakeMenu.ID));
        assertFalse(menu.owns(0));
        menu.close();
        assertFalse(menu.owns(FakeMenu.ID));
    }
}
