package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

record StandInData(Path program) {

    record Game(long pid, Integer exit) {

        boolean alive() {
            return exit == null && ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
        }
    }

    private static final String CONFIG = "stand-in.json";
    private static final String GAMES = "stand-in.games";
    private static final String HOLD = "stand-in.hold";

    Path folder() {
        return program.getParent();
    }

    void set(String key, Object value) {
        Path file = folder().resolve(CONFIG);
        try {
            Map<String, Object> config = new LinkedHashMap<>(Json.object(Json.parse(Files.readString(file))));
            config.put(key, value);
            Files.writeString(file, Json.write(config));
        } catch (IOException e) {
            throw new SmokeException("cannot change " + file + ": " + e);
        }
    }

    void hold(boolean held) {
        try {
            if (held) {
                Files.writeString(folder().resolve(HOLD), "");
            } else {
                Files.deleteIfExists(folder().resolve(HOLD));
            }
        } catch (IOException e) {
            throw new SmokeException("cannot hold the stand-in back: " + e);
        }
    }

    List<Game> games() {
        Path file = folder().resolve(GAMES);
        if (!Files.exists(file)) {
            return List.of();
        }
        Map<Long, Integer> games = new LinkedHashMap<>();
        try {
            for (String line : Files.readAllLines(file)) {
                String[] words = line.split(" ");
                if (words.length == 2 && words[0].equals("started")) {
                    games.put(Long.parseLong(words[1]), null);
                } else if (words.length == 3 && words[0].equals("ended")) {
                    games.put(Long.parseLong(words[1]), Integer.parseInt(words[2]));
                }
            }
        } catch (IOException e) {
            throw new SmokeException("cannot read " + file + ": " + e);
        }
        List<Game> found = new ArrayList<>();
        games.forEach((pid, exit) -> found.add(new Game(pid, exit)));
        return found;
    }

    Path instance() {
        Path instances = folder().resolve("instances");
        try (Stream<Path> listed = Files.list(instances)) {
            List<Path> ours = listed.filter(path -> path.getFileName().toString().startsWith("vitaminmcp-")).toList();
            if (ours.size() != 1) {
                throw new SmokeException("expected one instance of VitaminMCP in " + instances + ", found " + ours);
            }
            return ours.getFirst();
        } catch (IOException e) {
            throw new SmokeException("cannot list " + instances + ": " + e);
        }
    }
}
