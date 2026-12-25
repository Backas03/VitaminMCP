package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

final class PackMain {

    private PackMain() {
    }

    public static void main(String[] args) throws Exception {
        Spec spec = Spec.load(Path.of(args[0]));
        byte[] zip = Pack.build(spec, Path.of(args[1]));
        List<String> problems = PackCheck.problems(spec, zip);
        if (!problems.isEmpty()) {
            problems.forEach(System.err::println);
            System.exit(1);
        }
        Path target = Path.of(args[2]);
        Files.createDirectories(target.getParent());
        Files.write(target, zip);
        System.out.println(target + " sha256="
                + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(zip)));
    }
}
