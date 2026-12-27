package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

final class StartAndTell {

    private StartAndTell() {
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        List<String> given = Stream.of(args).map(arg -> URLDecoder.decode(arg, StandardCharsets.UTF_8)).toList();
        tell(new StartReport(Path.of(given.get(0))), ProcessHandle.of(Long.parseLong(given.get(1))).orElseThrow(),
                given.subList(2, given.size()));
    }

    static List<String> arguments(StartReport report, List<String> command) {
        return Stream.concat(Stream.of(report.file().toString(), Long.toString(ProcessHandle.current().pid())),
                        command.stream())
                .map(arg -> URLEncoder.encode(arg, StandardCharsets.UTF_8)).toList();
    }

    static void tell(StartReport report, ProcessHandle asker, List<String> command)
            throws IOException, InterruptedException {
        Process launcher;
        try {
            launcher = StartAndLeave.start(command);
        } catch (IOException refused) {
            report.refused(refused.getMessage());
            return;
        }
        report.started();
        while (report.isAwaited()) {
            if (launcher.waitFor(1, TimeUnit.SECONDS)) {
                report.ended(launcher.exitValue());
                return;
            }
            if (!asker.isAlive()) {
                report.close();
            }
        }
    }
}
