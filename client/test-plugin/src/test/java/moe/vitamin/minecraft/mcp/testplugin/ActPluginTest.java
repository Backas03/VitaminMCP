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

    public static final class Close {
        public int getContainerId() {
            return 111;
        }
    }

    public record Click(int containerId, short slotNum, byte buttonNum, String clickType) {
    }

    public static final class OlderClick {
        public int getContainerId() {
            return 111;
        }

        public int getSlotNum() {
            return 13;
        }

        public int getButtonNum() {
            return 1;
        }

        public String getClickType() {
            return "QUICK_MOVE";
        }
    }

    public record NewerClick(int containerId, short slotNum, byte buttonNum, String containerInput) {
    }

    @Test
    void readsTheContainerOfAClosePacket() {
        assertEquals(111, PacketFields.containerId(new Close()));
    }

    @Test
    void readsTheClickOfARecordPacket() {
        assertEquals(new PacketFields.Click(111, 13, 1, "QUICK_MOVE"),
                PacketFields.click(new Click(111, (short) 13, (byte) 1, "QUICK_MOVE")));
    }

    @Test
    void readsTheClickUnderTheNamesOfOlderAndNewerServers() {
        PacketFields.Click expected = new PacketFields.Click(111, 13, 1, "QUICK_MOVE");
        assertEquals(expected, PacketFields.click(new OlderClick()));
        assertEquals(expected, PacketFields.click(new NewerClick(111, (short) 13, (byte) 1, "QUICK_MOVE")));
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
