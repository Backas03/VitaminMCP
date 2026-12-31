package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

record Settings(
        String mc,
        int shots,
        String commands,
        String server,
        Path out,
        Path pack,
        Path serverJar,
        Path serverDirectory,
        String serverJava,
        boolean eula,
        Path clientDirectory,
        Path clientJavaHome,
        Check check,
        Path mcpJar,
        Path agentJar,
        Path velocityJar,
        Path bungeeJar,
        Path botRunner,
        Path testPluginJar,
        Launching launching,
        Path ffmpeg) {

    enum Check {
        CAPTURE, CONTROL, ATTACH, REFUSALS, PAIRING, PROXY, PROXY_BUNGEE, DIAGNOSE, ACT, LAUNCH, LAUNCH_ENDS,
        LAUNCH_PERSON
    }

    record Launching(Path standIn, Path modJars, Path runner, Path npmPackage, boolean windowsMedium) {
    }

    Path home() {
        return out.resolve("home");
    }

    int serverPort() {
        return Integer.parseInt(server.substring(server.lastIndexOf(':') + 1));
    }

    static Settings from(Spec spec, Function<String, String> property) {
        String mc = required(property, "mc");
        List<String> versions = spec.texts("versions");
        if (!versions.contains(mc)) {
            throw new IllegalArgumentException("mc must be one of " + versions);
        }
        String commands = required(property, "commands");
        if (!commands.equals("stdin") && !commands.equals("agent")) {
            throw new IllegalArgumentException("commands must be stdin or agent");
        }
        String server = Guard.loopbackAddress(
                or(property.apply("marker.server"), spec.text("server", "address")));
        boolean stdin = commands.equals("stdin");
        Check check = check(or(property.apply("checks"), "capture"));
        boolean proxy = check == Check.PROXY || check == Check.PROXY_BUNGEE;
        boolean agent = check == Check.ATTACH || check == Check.PAIRING || proxy || check == Check.DIAGNOSE
                || check == Check.ACT;
        boolean tool = check == Check.LAUNCH || check == Check.LAUNCH_ENDS || check == Check.LAUNCH_PERSON;
        agent = agent || tool;
        boolean launches = check == Check.REFUSALS || check == Check.PAIRING || proxy || check == Check.DIAGNOSE
                || check == Check.ACT;
        if ((agent || launches) && !stdin) {
            throw new IllegalArgumentException("checks=" + name(check) + " needs commands=stdin");
        }
        if (launches) {
            required(property, "client.dir");
        }
        return new Settings(
                mc,
                Integer.parseInt(or(property.apply("shots"), "20")),
                commands,
                server,
                Path.of(required(property, "marker.out")).toAbsolutePath().normalize(),
                path(property.apply("marker.pack")),
                stdin ? path(required(property, "server.jar")) : null,
                stdin ? path(required(property, "server.dir")) : null,
                or(property.apply("server.java"), "java"),
                "true".equals(property.apply("eula")),
                path(property.apply("client.dir")),
                path(property.apply("client.java.home")),
                check,
                agent || check == Check.REFUSALS || check == Check.CONTROL
                        ? path(required(property, "mcp.jar")) : null,
                agent ? path(required(property, "agent.jar")) : null,
                check == Check.PAIRING || check == Check.PROXY ? path(required(property, "velocity.jar")) : null,
                check == Check.PROXY_BUNGEE ? path(required(property, "bungee.jar")) : null,
                proxy ? path(required(property, "runner.script")) : null,
                check == Check.DIAGNOSE || check == Check.ACT ? path(required(property, "test.plugin.jar")) : null,
                tool ? new Launching(path(required(property, "launcher")), path(required(property, "mod.jars")),
                        path(required(property, "runner.script")), path(property.apply("npm.package")),
                        "true".equals(property.apply("windows.medium"))) : null,
                path(property.apply("ffmpeg")));
    }

    private static Check check(String checks) {
        for (Check check : Check.values()) {
            if (name(check).equals(checks)) {
                return check;
            }
        }
        throw new IllegalArgumentException("checks must be capture, control, attach, refusals, pairing, proxy, "
                + "proxy-bungee, diagnose, act, launch, launch-ends or launch-person");
    }

    private static String name(Check check) {
        return check.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static String required(Function<String, String> property, String name) {
        String value = property.apply(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("-P" + name + " is required");
        }
        return value;
    }

    private static String or(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static Path path(String value) {
        return value == null || value.isBlank() ? null : Path.of(value).toAbsolutePath().normalize();
    }
}
