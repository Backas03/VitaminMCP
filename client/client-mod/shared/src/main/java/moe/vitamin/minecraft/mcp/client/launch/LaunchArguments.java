package moe.vitamin.minecraft.mcp.client.launch;

import com.mojang.util.UndashedUuid;
import java.io.IOException;
import java.util.Optional;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.client.LaunchAddress;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;

record LaunchArguments(String address, String name, String player) {

    static Optional<LaunchArguments> ofOurStart(String[] arguments) {
        return Stream.of("--quickPlayMultiplayer", "--server")
                .map(option -> after(arguments, option))
                .filter(LaunchAddress::isOurs)
                .findFirst()
                .map(address -> new LaunchArguments(
                        address, after(arguments, "--username"), after(arguments, "--uuid")));
    }

    LifelineLine.Game game(ProcessHandle process) throws IOException {
        long started = process.info().startInstant()
                .orElseThrow(() -> new IOException("this system does not say when the game started"))
                .toEpochMilli();
        if (name != null && player != null) {
            try {
                return new LifelineLine.Game(process.pid(), started, UndashedUuid.fromStringLenient(player), name);
            } catch (IllegalArgumentException unusable) {
                throw nameless();
            }
        }
        throw nameless();
    }

    private static IOException nameless() {
        return new IOException("the launcher gave no usable name and UUID of the player");
    }

    private static String after(String[] arguments, String option) {
        for (int i = 0; i + 1 < arguments.length; i++) {
            if (arguments[i].equals(option)) {
                return arguments[i + 1];
            }
        }
        return null;
    }
}
