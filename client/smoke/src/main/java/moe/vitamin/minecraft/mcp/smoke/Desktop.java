package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Path;

interface Desktop extends AutoCloseable {

    void cover();

    void takeFocus();

    boolean covered();

    void photograph(Path file);

    void dumpGameThreads();

    boolean canMinimize();

    void minimize();

    void restore();

    @Override
    void close();
}
