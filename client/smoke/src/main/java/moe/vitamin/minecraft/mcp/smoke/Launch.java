package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Path;

import java.util.List;

record Launch(String run, String username, String server, Path pack, String allowed, List<String> options) {

    Launch(String run, String username, String server, Path pack, String allowed) {
        this(run, username, server, pack, allowed, List.of());
    }
}
