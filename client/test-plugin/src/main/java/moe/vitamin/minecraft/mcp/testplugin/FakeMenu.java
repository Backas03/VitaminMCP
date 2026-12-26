package moe.vitamin.minecraft.mcp.testplugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class FakeMenu {

    static final int ID = 111;
    static final int SIZE = 27;
    static final int BUY = 13;
    static final int MARKED = 9;
    static final String TITLE = "VitaminMCP Packet Shop";

    enum Item {
        NONE, BUY, BOUGHT
    }

    interface Wire {
        void open(int id, String title);

        void fill(int id, int stateId, List<Item> items);
    }

    private final String player;
    private final Wire wire;
    private final ActLog log;
    private final List<Item> items = new ArrayList<>(Collections.nCopies(SIZE, Item.NONE));
    private int stateId;
    private volatile boolean open;

    FakeMenu(String player, Wire wire, ActLog log) {
        this.player = player;
        this.wire = wire;
        this.log = log;
    }

    void open() {
        Collections.fill(items, Item.NONE);
        items.set(BUY, Item.BUY);
        open = true;
        wire.open(ID, TITLE);
        send();
    }

    boolean owns(int containerId) {
        return open && containerId == ID;
    }

    void click(int slot, int button, String type) {
        log.say("packet-click", player, "slot=" + slot + " button=" + button + " type=" + type);
        if (slot == BUY) {
            Collections.fill(items.subList(0, MARKED), Item.BOUGHT);
        }
        send();
    }

    void close() {
        open = false;
        log.say("packet-close", player, "");
    }

    private void send() {
        wire.fill(ID, ++stateId, List.copyOf(items));
    }
}
