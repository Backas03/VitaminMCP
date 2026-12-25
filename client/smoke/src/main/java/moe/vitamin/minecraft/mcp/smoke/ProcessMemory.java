package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

final class ProcessMemory {

    private static final String OS = System.getProperty("os.name").toLowerCase(Locale.ROOT);

    private ProcessMemory() {
    }

    static Map<String, Object> of(ProcessHandle root) {
        List<Object> processes = new ArrayList<>();
        root.descendants()
                .filter(handle -> handle.info().command().orElse("").contains("java"))
                .forEach(handle -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("pid", handle.pid());
                    entry.put("game", handle.info().commandLine().map(line -> line.contains("KnotClient")).orElse(null));
                    entry.put("bytes", bytes(handle.pid()));
                    processes.add(entry);
                });
        Map<String, Object> memory = new LinkedHashMap<>();
        memory.put("metric", OS.startsWith("mac") ? "resident size before quit" : "peak resident size");
        memory.put("javaProcesses", processes);
        return memory;
    }

    static Long bytes(long pid) {
        try {
            if (OS.startsWith("windows")) {
                return Long.parseLong(output("powershell", "-NoProfile", "-Command",
                        "(Get-Process -Id " + pid + ").PeakWorkingSet64"));
            }
            if (OS.startsWith("mac")) {
                return Long.parseLong(output("ps", "-o", "rss=", "-p", Long.toString(pid))) * 1024;
            }
            for (String line : Files.readAllLines(Path.of("/proc/" + pid + "/status"))) {
                if (line.startsWith("VmHWM:")) {
                    return Long.parseLong(line.replaceAll("\\D", "")) * 1024;
                }
            }
            return null;
        } catch (IOException | NumberFormatException e) {
            return null;
        }
    }

    private static String output(String... command) throws IOException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        try {
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return text;
    }
}
