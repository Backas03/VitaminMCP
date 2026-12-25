package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;

final class JudgeMain {

    private JudgeMain() {
    }

    public static void main(String[] args) throws IOException {
        System.exit(run(args, System.out));
    }

    static int run(String[] args, PrintStream out) throws IOException {
        if (args.length != 2 || !Files.isDirectory(Path.of(args[1]))) {
            out.println("usage: judge -Pdir=<directory of captures>");
            return Judge.UNUSABLE;
        }
        Path directory = Path.of(args[1]);
        Judge.Verdict verdict = new Judge(Spec.load(Path.of(args[0]))).judge(directory);
        verdict.messages().forEach(out::println);
        Files.writeString(directory.resolve("judge.json"), Json.write(verdict.report()));
        out.println("judge: exit " + verdict.exitCode());
        return verdict.exitCode();
    }
}
