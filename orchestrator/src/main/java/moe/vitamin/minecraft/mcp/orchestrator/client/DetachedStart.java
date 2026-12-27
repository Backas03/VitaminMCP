package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class DetachedStart {

    private static final List<String> SETSID = List.of("setsid", "-f");
    private static final List<String> PERL = List.of("perl", "-MPOSIX", "-e",
            "defined(my $child = fork) or exit 1; exit 0 if $child; POSIX::setsid(); exec { $ARGV[0] } @ARGV");
    private static final List<String> TELLING = List.of("sh", "-c",
            "exec 2>/dev/null; \"$@\" >/dev/null; echo \"" + StartReport.ENDED + "$?\"", "sh");
    private static final String NEEDS_ADMINISTRATOR = "error=740,";
    private static final Set<String> PASSED_ON = Set.of(
            "path", "home", "user", "logname", "shell", "lang", "language", "tz", "tmpdir", "temp", "tmp",
            "display", "wayland_display", "xauthority", "desktop_session", "dbus_session_bus_address",
            "__cf_user_text_encoding",
            "http_proxy", "https_proxy", "ftp_proxy", "all_proxy", "no_proxy",
            "systemroot", "systemdrive", "windir", "comspec", "pathext", "os", "computername", "sessionname",
            "logonserver", "username", "userdomain", "userdomain_roamingprofile", "userprofile", "homedrive",
            "homepath", "appdata", "localappdata", "programdata", "allusersprofile", "public", "programfiles",
            "programfiles(x86)", "programw6432", "commonprogramfiles", "commonprogramfiles(x86)",
            "commonprogramw6432", "number_of_processors", "processor_architecture", "processor_identifier",
            "processor_level", "processor_revision");
    private static final List<String> PASSED_ON_WITH = List.of("lc_", "xdg_", "qt_");

    private DetachedStart() {
    }

    static ClientLauncher.Started start(Path executable, List<String> arguments) throws IOException {
        if (!SystemTool.isProgram(executable)) {
            throw new IOException(executable + " is not a program of this system");
        }
        List<String> launcher = new ArrayList<>(List.of(executable.toString()));
        launcher.addAll(arguments);
        StartReport report = StartReport.create();
        boolean started = false;
        try {
            if (SystemTool.WINDOWS) {
                List<String> teller = new ArrayList<>(helper(StartAndTell.class));
                teller.addAll(StartAndTell.arguments(report, launcher));
                judge(SystemTool.run(quiet(helper(StartAndLeave.class)), String.join("\n", teller), SystemTool.LIMIT));
                report.awaitStart(SystemTool.LIMIT);
            } else if (!runs(SETSID, launcher, executable, report) && !runs(PERL, launcher, executable, report)) {
                throw new IOException("neither setsid nor perl could start it");
            }
            started = true;
            return report;
        } finally {
            if (!started) {
                report.close();
            }
        }
    }

    static boolean isPassedOn(String variable) {
        String name = variable.toLowerCase(Locale.ROOT);
        return PASSED_ON.contains(name) || PASSED_ON_WITH.stream().anyMatch(name::startsWith);
    }

    static List<String> helper(Class<?> part) throws IOException {
        try {
            Path ours = Path.of(part.getProtectionDomain().getCodeSource().getLocation().toURI());
            String java = SystemTool.WINDOWS ? "java.exe" : "java";
            return List.of(Path.of(System.getProperty("java.home"), "bin", java).toString(),
                    "-cp", ours.toString(), part.getName());
        } catch (URISyntaxException unusable) {
            throw new IOException("the program files of VitaminMCP were not found", unusable);
        }
    }

    static void judge(SystemTool.Answer helper) throws IOException {
        if (helper.ended() && helper.exit() == 0) {
            return;
        }
        if (!helper.ended() || helper.exit() != StartAndLeave.REFUSED) {
            throw new UnknownStartException("the program that starts MultiMC gave no answer");
        }
        throw refusal(helper.text());
    }

    static IOException refusal(String why) {
        return new IOException(why.contains(NEEDS_ADMINISTRATOR)
                ? "Windows is set to run it only as administrator, and VitaminMCP starts nothing with those rights. The "
                        + "person can turn that off in the properties of the program."
                : why);
    }

    private static boolean runs(List<String> detach, List<String> launcher, Path executable, StartReport report)
            throws IOException {
        List<String> command = new ArrayList<>(detach);
        command.addAll(TELLING);
        command.addAll(launcher);
        SystemTool.Answer answer;
        try {
            answer = SystemTool.run(quiet(command)
                    .directory(executable.getParent().toFile())
                    .redirectInput(StartAndLeave.NOTHING)
                    .redirectOutput(report.file().toFile()), "", SystemTool.LIMIT);
        } catch (IOException notInstalled) {
            return false;
        }
        if (!answer.ended()) {
            throw new UnknownStartException(detach.getFirst() + " gave no answer");
        }
        return answer.exit() == 0;
    }

    private static ProcessBuilder quiet(List<String> command) {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().keySet().removeIf(variable -> !isPassedOn(variable));
        return builder;
    }
}
