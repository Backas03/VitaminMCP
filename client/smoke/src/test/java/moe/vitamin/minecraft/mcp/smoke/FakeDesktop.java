package moe.vitamin.minecraft.mcp.smoke;

import java.awt.Point;
import java.nio.file.Path;

final class FakeDesktop implements Desktop {

    private final FakeClient client;
    boolean covers = true;
    boolean takesFocus = true;
    boolean canMinimize;
    boolean covered;
    boolean dumped;
    boolean closed;
    int coversNeeded = 1;
    int coversOpened;
    String refusal = "not_rendering";

    FakeDesktop(FakeClient client) {
        this.client = client;
        client.focused = true;
    }

    @Override
    public void cover() {
        coversOpened++;
        covered = covers && coversOpened >= coversNeeded;
    }

    @Override
    public void takeFocus() {
        client.focused = !takesFocus;
    }

    @Override
    public boolean covered() {
        return covered;
    }

    @Override
    public void photograph(Path file) {
    }

    @Override
    public String focusHolder() {
        return client.focused ? "game" : "cover";
    }

    @Override
    public void dumpGameThreads() {
        dumped = true;
    }

    Point pointer = new Point(100, 100);
    boolean movable = true;
    boolean trappedByTheGame;

    @Override
    public Point pointer() {
        return new Point(pointer);
    }

    @Override
    public void movePointer(Point to) {
        if (movable) {
            pointer = new Point(to);
        }
    }

    @Override
    public boolean canMinimize() {
        return canMinimize;
    }

    @Override
    public void minimize() {
        client.refusal = refusal;
        client.minimized = true;
    }

    @Override
    public void restore() {
        client.minimized = false;
    }

    @Override
    public void close() {
        closed = true;
    }
}
