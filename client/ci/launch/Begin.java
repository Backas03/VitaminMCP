import java.nio.file.Path;
import java.time.Duration;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher;

public class Begin {

    public static void main(String[] args) throws Exception {
        boolean started;
        try (ClientLauncher launcher = new ClientLauncher(args[0], null)) {
            ClientLauncher.Status status = launcher.begin(new ClientLauncher.Request("lab", Integer.parseInt(args[2]),
                    "1.21.8", Path.of(args[1]), false, (id, name) -> false));
            while (status.phase() == ClientLauncher.Phase.WAITING_FOR_LAUNCHER
                    && status.elapsed().compareTo(Duration.ofMinutes(5)) < 0) {
                status = launcher.await(Duration.ofSeconds(5));
            }
            System.out.println("phase=" + status.phase() + " seconds=" + status.elapsed().toSeconds()
                    + " message=" + status.message());
            started = status.phase() == ClientLauncher.Phase.STARTING;
        }
        System.exit(started ? 0 : 1);
    }
}
