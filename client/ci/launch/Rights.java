import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher;
import moe.vitamin.minecraft.mcp.orchestrator.client.LaunchException;

public class Rights {

    public static void main(String[] args) throws Exception {
        StringBuilder report = new StringBuilder();
        report.append("user=").append(System.getProperty("user.name")).append('\n');
        if (System.getProperty("os.name").startsWith("Windows")) {
            Process whoami = new ProcessBuilder(System.getenv("SystemRoot") + "\\System32\\whoami.exe",
                    "/groups", "/fo", "csv", "/nh").redirectErrorStream(true).start();
            String groups = new String(whoami.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            report.append("integrity=").append(String.join(" ",
                    Pattern.compile("S-1-16-\\d+").matcher(groups).results().map(found -> found.group()).toList()))
                    .append('\n');
        }
        try (ClientLauncher launcher = new ClientLauncher(null, null)) {
            launcher.begin(new ClientLauncher.Request(
                    "lab", 25565, "1.21.8", Path.of("none.jar"), false, (id, name) -> false));
            report.append("launcher=STARTED\n");
        } catch (LaunchException refused) {
            report.append("launcher=").append(refused.error()).append(' ').append(refused.getMessage()).append('\n');
        }
        System.out.print(report);
        if (args.length > 0) {
            Files.writeString(Path.of(args[0]), report, StandardCharsets.UTF_8);
        }
    }
}
