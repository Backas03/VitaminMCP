package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

final class StartAndLeave {

    static final int REFUSED = 23;
    static final File NOTHING =
            new File(System.getProperty("os.name").startsWith("Windows") ? "NUL" : "/dev/null");

    private StartAndLeave() {
    }

    public static void main(String[] none) throws IOException {
        int exit = start(System.in, System.out);
        System.out.flush();
        System.exit(exit);
    }

    static int start(InputStream request, OutputStream answer) throws IOException {
        List<String> command = List.of(new String(request.readAllBytes(), StandardCharsets.UTF_8).split("\n"));
        try {
            start(command);
        } catch (IOException refused) {
            answer.write(refused.getMessage().getBytes(StandardCharsets.UTF_8));
            return REFUSED;
        }
        return 0;
    }

    static Process start(List<String> command) throws IOException {
        return new ProcessBuilder(command)
                .directory(new File(command.getFirst()).getParentFile())
                .redirectInput(NOTHING)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }
}
