import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

public class Left {

    public static void main(String[] args) throws Exception {
        Optional<ProcessHandle> parent = ProcessHandle.current().parent();
        if (parent.isPresent()) {
            parent.get().onExit().get(60, TimeUnit.SECONDS);
        }
        Path marker = Path.of(args[0]);
        Path written = Path.of(args[0] + ".tmp");
        Files.writeString(written, "ran after the helper had ended; arguments=" + String.join("|", args));
        Files.move(written, marker, StandardCopyOption.ATOMIC_MOVE);
    }
}
