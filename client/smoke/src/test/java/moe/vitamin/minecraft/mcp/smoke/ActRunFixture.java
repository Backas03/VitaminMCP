package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

abstract class ActRunFixture {

    @TempDir
    Path out;

    FakeGame game;

    @BeforeEach
    void start() throws IOException {
        game = new FakeGame(out);
    }

    @AfterEach
    void stop() {
        game.client.close();
    }

    Checks act(ActRun.Plan plan) {
        ActRun run = new ActRun(Screens.spec(), game, () -> game, out, Path.of("pack.zip"), game.configs(),
                client -> game.desktop, plan.linux() ? game : null, plan.linux() ? game.trap() : null, plan, 2,
                new SmokeRun.Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5)),
                new Scene.Patience(Duration.ofSeconds(2), Duration.ofMillis(700), Duration.ofSeconds(1)));
        run.run(new DiagnoseRun.Site("act", game, 25565, 25595), game.log(),
                visit -> visit.accept(new DiagnoseRun.Site("read-only", game, 25566, 25596)));
        return run.checks();
    }

    Checks linux() {
        return act(new ActRun.Plan(true, true, "1.21.8"));
    }
}
