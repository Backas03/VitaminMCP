package moe.vitamin.minecraft.mcp.smoke;

import java.awt.Point;
import java.nio.file.Path;

interface Desktop extends AutoCloseable {

    void cover();

    void takeFocus();

    boolean covered();

    void photograph(Path file);

    String focusHolder();

    void dumpGameThreads();

    Point pointer();

    void movePointer(Point to);

    boolean canMinimize();

    void minimize();

    void restore();

    @Override
    void close();
}
