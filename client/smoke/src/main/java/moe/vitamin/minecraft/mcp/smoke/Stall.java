package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

final class Stall {

    interface Attempt<T> {
        T run() throws IOException;
    }

    interface Arrival {
        void of(RunningClient client) throws IOException;
    }

    static final String NOTE = "startedAgainAfterAStallInConfiguration";
    private static final String NO_PROTOCOL = "Pipeline has no outbound protocol configured";
    private static final Set<String> KEEP_ALIVE_OF_THE_GAME = Set.of("ServerboundKeepAlivePacket", "class_2827@");
    private static final Pattern OF_THE_SERVER = Pattern.compile(Pattern.quote("Internal Exception: "
            + "io.netty.handler.codec.EncoderException: " + NO_PROTOCOL + ", can't process packet "
            + "net.minecraft.network.protocol.common.ClientboundKeepAlivePacket@") + "[\\da-f]+$");

    private final Consumer<String> told;
    private boolean met;

    Stall(Consumer<String> told) {
        this.told = told;
    }

    static Stall noted(Supplier<String> check, BiConsumer<String, Object> notes) {
        return new Stall(reason -> {
            String name = String.valueOf(check.get());
            System.out.println("::warning::" + name + ": started the game once more after "
                    + reason.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A"));
            notes.accept(NOTE, Map.of("check", name, "reason", reason));
        });
    }

    static boolean ofTheServer(String reason) {
        return OF_THE_SERVER.matcher(reason).find();
    }

    private static boolean ofTheGame(String reason) {
        return reason.contains(NO_PROTOCOL) && KEEP_ALIVE_OF_THE_GAME.stream().anyMatch(reason::contains);
    }

    boolean startsAgain(String reason) {
        if (met || !ofTheGame(reason) && !ofTheServer(reason)) {
            return false;
        }
        met = true;
        told.accept(reason);
        return true;
    }

    <T> T joining(Attempt<T> attempt) throws IOException {
        try {
            return attempt.run();
        } catch (JoinStalled stalled) {
            if (!startsAgain(stalled.line())) {
                throw stalled;
            }
            return attempt.run();
        }
    }

    RunningClient arrived(Joins joins, String player, Supplier<RunningClient> game, Arrival arrival)
            throws IOException {
        return joining(() -> {
            joins.forget(player);
            RunningClient client = game.get();
            try {
                arrival.of(client);
                return client;
            } catch (IOException | RuntimeException e) {
                client.close();
                throw e;
            }
        });
    }
}
