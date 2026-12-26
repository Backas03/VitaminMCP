package moe.vitamin.minecraft.mcp.contract.client;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

public sealed interface LifelineLine {

    int LONGEST = 512;

    record GameSecret(String secret) implements LifelineLine {
        public GameSecret {
            LaunchTicket.checkSecret(secret);
        }

        @Override
        public String toString() {
            return "GameSecret";
        }
    }

    record ServerSecret(String secret) implements LifelineLine {
        public ServerSecret {
            LaunchTicket.checkSecret(secret);
        }

        @Override
        public String toString() {
            return "ServerSecret";
        }
    }

    record Game(long pid, long started, UUID player, String name) implements LifelineLine {
        public Game {
            if (pid < 1 || started < 0) {
                throw new IllegalArgumentException("No process has pid " + pid + " and start time " + started);
            }
            Objects.requireNonNull(player, "player");
            if (!Pattern.matches("[^\\p{Cntrl}]{1,64}", Objects.requireNonNull(name, "name"))
                    || !name.equals(name.strip())) {
                throw new IllegalArgumentException("Not a player name");
            }
        }
    }

    record Start() implements LifelineLine {
    }

    record Joining() implements LifelineLine {
    }

    record Join() implements LifelineLine {
    }

    record Instance(UUID instanceId) implements LifelineLine {
        public Instance {
            Objects.requireNonNull(instanceId, "instanceId");
        }
    }

    record Refused(String reason) implements LifelineLine {
        public Refused {
            if (!Pattern.matches("[a-z_]{1,40}", Objects.requireNonNull(reason, "reason"))) {
                throw new IllegalArgumentException("Not a reason");
            }
        }
    }

    default String text() {
        return switch (this) {
            case GameSecret line -> "game-secret " + line.secret();
            case ServerSecret line -> "server-secret " + line.secret();
            case Game line -> "game " + line.pid() + " " + line.started() + " " + line.player() + " " + line.name();
            case Start line -> "start";
            case Joining line -> "joining";
            case Join line -> "join";
            case Instance line -> "instance " + line.instanceId();
            case Refused line -> "refused " + line.reason();
        };
    }

    static LifelineLine parse(String text) {
        int space = text.indexOf(' ');
        String kind = space < 0 ? text : text.substring(0, space);
        String rest = space < 0 ? "" : text.substring(space + 1);
        LifelineLine line = switch (kind) {
            case "game-secret" -> new GameSecret(rest);
            case "server-secret" -> new ServerSecret(rest);
            case "game" -> game(rest.split(" ", 4));
            case "start" -> new Start();
            case "joining" -> new Joining();
            case "join" -> new Join();
            case "instance" -> new Instance(UUID.fromString(rest));
            case "refused" -> new Refused(rest);
            default -> throw new IllegalArgumentException("Not a line of the lifeline");
        };
        if (!line.text().equals(text)) {
            throw new IllegalArgumentException("Not a line of the lifeline");
        }
        return line;
    }

    default void write(OutputStream out) throws IOException {
        byte[] bytes = (text() + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LONGEST) {
            throw new IOException("The line is too long for the lifeline");
        }
        out.write(bytes);
        out.flush();
    }

    static LifelineLine read(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int next = in.read(); next != '\n'; next = in.read()) {
            if (next < 0) {
                throw new EOFException("The lifeline was closed");
            }
            if (bytes.size() == LONGEST - 1) {
                throw new IOException("The line is too long for the lifeline");
            }
            bytes.write(next);
        }
        try {
            return parse(bytes.toString(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException unusable) {
            throw new IOException("The other side of the lifeline sent something else", unusable);
        }
    }

    private static Game game(String[] parts) {
        if (parts.length != 4) {
            throw new IllegalArgumentException("Not a line of the lifeline");
        }
        return new Game(Long.parseLong(parts[0]), Long.parseLong(parts[1]), UUID.fromString(parts[2]), parts[3]);
    }
}
