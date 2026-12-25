package moe.vitamin.minecraft.mcp.smoke;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class FakeTransport implements Transport {

    final List<String> log = new ArrayList<>();
    final Spec spec = Screens.spec();
    volatile String shown = "none";
    Consumer<String> onCommand = command -> {
    };
    Predicate<String> reaches = condition -> true;

    @Override
    public void run(List<String> commands) {
        log.addAll(commands);
        for (String set : List.of("a", "b")) {
            if (commands.equals(spec.texts("server", "show", set))) {
                shown = set;
            }
        }
        commands.forEach(onCommand);
    }

    @Override
    public void awaitPlayer(String name) {
        log.add("await player " + name);
    }

    @Override
    public void awaitPlayerAt(String name, double x, double y, double z) {
        log.add("await position");
    }

    @Override
    public void awaitBlock(int x, int y, int z, String block) {
        log.add("await " + block);
    }

    @Override
    public void awaitTicks(int ticks) {
        log.add("await " + ticks + " ticks");
    }

    @Override
    public boolean reaches(String condition, Duration within) {
        return reaches.test(condition);
    }

    @Override
    public void close() {
    }
}
