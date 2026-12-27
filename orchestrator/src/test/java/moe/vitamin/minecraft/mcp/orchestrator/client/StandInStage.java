package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Limits;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Phase;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Request;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Starter;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Status;

final class StandInStage {

    final Stage stage;
    final Path files;
    final Path program;
    final ClientLauncher launcher;

    private final List<Process> processes = new ArrayList<>();

    StandInStage(Path temporary, boolean needsAProgram, Starter starter) throws IOException {
        stage = new Stage(temporary);
        files = StandIn.prepare(stage.launcherFolder, stage.home);
        program = needsAProgram ? StandIn.program(stage.launcherFolder) : stage.executable;
        launcher = new ClientLauncher(program.toString(), null, () -> true, starter, GameProcess::end, Limits.USUAL);
        Files.writeString(files.resolve("program"), program.toString());
        Files.writeString(files.resolve("mod"), stage.modJar.toString());
    }

    Request request() {
        return new Request("a", 25565, "1.21.8", stage.modJar, false, (player, name) -> false);
    }

    void play() throws Exception {
        Status status = launcher.begin(request());
        while (status.phase() != Phase.JOINING || status.instanceId().isEmpty()) {
            assertTrue(status.failure().isEmpty(), status.message());
            assertTrue(status.elapsed().compareTo(Duration.ofSeconds(50)) < 0, status.message());
            status = launcher.await(Duration.ofSeconds(10));
        }
        assertEquals(Optional.of(StandIn.INSTANCE), status.instanceId());
    }

    Process start(String classPath, String... role) throws IOException {
        Process process = new ProcessBuilder(StandIn.java(classPath, role))
                .directory(stage.launcherFolder.toFile())
                .start();
        processes.add(process);
        return process;
    }

    String written(String name) throws Exception {
        long until = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (!Files.exists(files.resolve(name))) {
            if (System.nanoTime() > until) {
                throw new TimeoutException(name + " was not written; there is " + Stage.names(files));
            }
            Thread.sleep(20);
        }
        return Files.readString(files.resolve(name));
    }

    Optional<ProcessHandle> running(String name) throws IOException {
        Path file = files.resolve(name);
        return Files.exists(file) ? StandIn.process(Files.readString(file)) : Optional.empty();
    }

    void ends(String name) throws Exception {
        Optional<ProcessHandle> process = running(name);
        if (process.isPresent()) {
            process.get().onExit().get(10, TimeUnit.SECONDS);
        }
    }

    void close() throws Exception {
        launcher.close();
        for (Process process : processes) {
            process.destroyForcibly();
            assertTrue(process.waitFor(20, TimeUnit.SECONDS));
        }
        for (String name : List.of("game.pid", "launcher.pid", "resident.pid")) {
            Optional<ProcessHandle> left = running(name);
            if (left.isPresent()) {
                left.get().destroyForcibly();
                left.get().onExit().get(20, TimeUnit.SECONDS);
            }
        }
        Optional<ProcessHandle> outer = running("launcher.parent")
                .filter(parent -> parent.info().command().orElse("").endsWith("StandIn.exe"));
        if (outer.isPresent()) {
            outer.get().onExit().get(20, TimeUnit.SECONDS);
        }
        stage.close();
    }
}
