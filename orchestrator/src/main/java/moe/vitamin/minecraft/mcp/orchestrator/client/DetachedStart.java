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

    static void start(Path executable, List<String> arguments) throws IOException {
        if (!SystemTool.isProgram(executable)) {
            throw new IOException(executable + " is not a program of this system");
        }
        List<String> launcher = new ArrayList<>(List.of(executable.toString()));
        launcher.addAll(arguments);
        if (SystemTool.WINDOWS) {
            judge(SystemTool.run(quiet(helper()), String.join("\n", launcher), SystemTool.LIMIT));
        } else if (!runs(SETSID, launcher, executable) && !runs(PERL, launcher, executable)) {
            throw new IOException("neither setsid nor perl could start it");
        }
    }

    static boolean isPassedOn(String variable) {
        String name = variable.toLowerCase(Locale.ROOT);
        return PASSED_ON.contains(name) || PASSED_ON_WITH.stream().anyMatch(name::startsWith);
    }

    static List<String> helper() throws IOException {
        try {
            Path ours = Path.of(StartAndLeave.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            String java = SystemTool.WINDOWS ? "java.exe" : "java";
            return List.of(Path.of(System.getProperty("java.home"), "bin", java).toString(),
                    "-cp", ours.toString(), StartAndLeave.class.getName());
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
        if (helper.text().contains(NEEDS_ADMINISTRATOR)) {
            throw new IOException("Windows is set to run it only as administrator, and VitaminMCP starts nothing with "
                    + "those rights. The person can turn that off in the properties of the program.");
        }
        throw new IOException(helper.text());
    }

    private static boolean runs(List<String> detach, List<String> launcher, Path executable) throws IOException {
        List<String> command = new ArrayList<>(detach);
        command.addAll(launcher);
        SystemTool.Answer answer;
        try {
            answer = SystemTool.run(quiet(command)
                    .directory(executable.getParent().toFile())
                    .redirectInput(StartAndLeave.NOTHING)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD), "", SystemTool.LIMIT);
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
