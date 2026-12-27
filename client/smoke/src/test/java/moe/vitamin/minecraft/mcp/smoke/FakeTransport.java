package moe.vitamin.minecraft.mcp.smoke;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

class FakeTransport implements Transport {

    final List<String> log = new ArrayList<>();
    final Spec spec = Screens.spec();
    volatile String shown = "none";
    Consumer<String> onCommand = command -> {
    };
    Predicate<String> reaches = condition -> true;
    final Map<String, Duration> waited = new LinkedHashMap<>();
    String position = "unknown";
    java.util.function.Supplier<String> whereabouts = () -> position;
    final Joins joins = new Joins();

    @Override
    public Joins joins() {
        return joins;
    }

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
        joins.requireNoStall(name);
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
        waited.put(condition, within);
        return reaches.test(condition);
    }

    @Override
    public String whereIs(String player) {
        return whereabouts.get();
    }

    @Override
    public void close() {
    }
}
