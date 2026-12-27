import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.util.ArrayList;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher;
import moe.vitamin.minecraft.mcp.orchestrator.client.LaunchException;

public class Rights {

    private static String denied() throws java.io.IOException {
        Path file = Files.writeString(Files.createTempFile("denied", ".txt"), "secret");
        if (!System.getProperty("os.name").startsWith("Windows")) {
            return "";
        }
        AclFileAttributeView view = Files.getFileAttributeView(file, AclFileAttributeView.class);
        List<AclEntry> before = view.getAcl();
        List<AclEntry> denied = new ArrayList<>(before);
        denied.addFirst(AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(Files.getOwner(file))
                .setPermissions(AclEntryPermission.READ_DATA).build());
        view.setAcl(denied);
        String said = "owner=" + Files.getOwner(file).getName() + "\n";
        try {
            Files.readString(file);
            said += "a-denied-file=read\n";
        } catch (AccessDeniedException refused) {
            said += "a-denied-file=refused\n";
        } finally {
            view.setAcl(before);
            Files.delete(file);
        }
        return said;
    }

    public static void main(String[] args) throws Exception {
        StringBuilder report = new StringBuilder();
        report.append("user=").append(System.getProperty("user.name")).append('\n');
        if (System.getProperty("os.name").startsWith("Windows")) {
            Process whoami = new ProcessBuilder(System.getenv("SystemRoot") + "\\System32\\whoami.exe",
                    "/groups", "/fo", "csv", "/nh").redirectErrorStream(true).start();
            String groups = new String(whoami.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Process who = new ProcessBuilder(System.getenv("SystemRoot") + "\\System32\\whoami.exe",
                    "/user", "/fo", "csv", "/nh").redirectErrorStream(true).start();
            report.append("token=")
                    .append(new String(who.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip())
                    .append('\n');
            report.append("integrity=").append(String.join(" ",
                    Pattern.compile("S-1-16-\\d+").matcher(groups).results().map(found -> found.group()).toList()))
                    .append('\n');
        }
        report.append(denied());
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
