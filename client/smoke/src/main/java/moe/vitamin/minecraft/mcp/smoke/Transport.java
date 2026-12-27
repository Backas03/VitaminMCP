package moe.vitamin.minecraft.mcp.smoke;

import java.time.Duration;
import java.util.List;

interface Transport extends AutoCloseable {

    void run(List<String> commands);

    default void together(List<String> commands) {
        run(commands);
    }

    void awaitPlayer(String name);

    void awaitPlayerAt(String name, double x, double y, double z);

    void awaitBlock(int x, int y, int z, String block);

    void awaitTicks(int ticks);

    boolean reaches(String condition, Duration within);

    default String whereIs(String player) {
        return "not known over this transport";
    }

    default Joins joins() {
        return new Joins();
    }

    @Override
    void close();

    static void rejectFailure(String command, List<String> output) {
        for (String line : output) {
            for (String failure : List.of("Unknown or incomplete command", "Incorrect argument for command",
                    "No player was found", "No entity was found", "That position is not loaded")) {
                if (line.contains(failure)) {
                    throw new SmokeException("command failed: " + command + " -> " + line);
                }
            }
        }
    }
}
