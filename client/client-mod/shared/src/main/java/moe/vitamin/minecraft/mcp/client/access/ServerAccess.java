package moe.vitamin.minecraft.mcp.client.access;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ServerAccess {

    public interface Reader {
        ModConfig read(Path file) throws IOException;
    }

    private record Stamp(FileTime modified, long size) {
    }

    static final int MOST_LEFT = 256;

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final int NAMES_MILLIS = 500;
    private static final ModConfig UNREADABLE = new ModConfig(AllowedServers.NONE, false, List.of());

    private final Object reading = new Object();
    private final Path file;
    private final Reader reader;
    private final Function<String, List<InetAddress>> names;
    private final Executor lookups;

    private final Deque<Visit> left = new ArrayDeque<>();

    private Stamp stamp;
    private Visit current;
    private volatile ModConfig config;
    private volatile CompletableFuture<Void> lookup = CompletableFuture.completedFuture(null);

    public ServerAccess(Path file, Function<String, List<InetAddress>> names, Executor lookups) {
        this(file, ModConfig::load, names, lookups);
    }

    public ServerAccess(Path file, Reader reader, Function<String, List<InetAddress>> names, Executor lookups) {
        this.file = file;
        this.reader = reader;
        this.names = names;
        this.lookups = lookups;
        ModConfig.createIfMissing(file);
        this.config = read(stamp());
    }

    public boolean control() {
        return config.control();
    }

    public List<String> proxyCommands() {
        return config.proxyCommands();
    }

    public synchronized Visit enter(InetSocketAddress dialed, InetSocketAddress remote) {
        if (current != null && current.access() != Visit.Access.RELAYED) {
            left.addLast(current);
        }
        if (left.size() > MOST_LEFT) {
            left.removeFirst().judged(Visit.Access.NOT_LISTED);
        }
        current = new Visit(dialed, remote);
        judge(current, config);
        return current;
    }

    public BooleanSupplier permission(InetSocketAddress server) {
        AllowedServers servers = config.allowedServers();
        boolean allowed = servers.allows(server, names);
        return () -> allowed && config.allowedServers().equals(servers);
    }

    public void reread() {
        synchronized (reading) {
            Stamp now = stamp();
            if (!Objects.equals(now, stamp)) {
                apply(read(now));
            } else {
                retryUnknownNames();
            }
        }
    }

    public void refresh() {
        reread();
        try {
            lookup.get(NAMES_MILLIS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException slow) {
            LOGGER.warn("Looking up the names in allowed-servers takes longer than {} ms", NAMES_MILLIS);
        } catch (ExecutionException failure) {
            LOGGER.warn("The names in allowed-servers could not be looked up", failure.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private ModConfig read(Stamp now) {
        try {
            ModConfig read = reader.read(file);
            stamp = now;
            return read;
        } catch (IOException unreadable) {
            stamp = null;
            LOGGER.error("No server is allowed because {} cannot be read: {}", file, unreadable.toString());
            return UNREADABLE;
        }
    }

    private synchronized void apply(ModConfig changed) {
        config = changed;
        for (Visit visit : left) {
            visit.judged(changed.allowedServers().allows(visit.remote(), name -> List.of())
                    ? Visit.Access.ALLOWED : Visit.Access.NOT_LISTED);
        }
        if (current != null) {
            judge(current, changed);
        }
    }

    private synchronized void retryUnknownNames() {
        if (current != null && current.access() == Visit.Access.NAME_UNKNOWN) {
            judge(current, config);
        }
    }

    private void judge(Visit visit, ModConfig by) {
        lookup = CompletableFuture.completedFuture(null);
        if (visit.access() == Visit.Access.RELAYED) {
            return;
        }
        if (by == UNREADABLE) {
            visit.judged(Visit.Access.LIST_UNREADABLE);
            return;
        }
        AllowedServers servers = by.allowedServers();
        List<String> unasked = new ArrayList<>();
        if (servers.allows(visit.remote(), name -> note(name, List.of(), unasked))) {
            visit.judged(Visit.Access.ALLOWED);
        } else if (unasked.isEmpty()) {
            visit.judged(Visit.Access.NOT_LISTED);
        } else {
            visit.judged(Visit.Access.LOOKING_UP);
            lookup = CompletableFuture.runAsync(() -> lookUp(visit, servers), lookups);
        }
    }

    private void lookUp(Visit visit, AllowedServers servers) {
        List<String> unknown = new ArrayList<>();
        boolean named = servers.allows(visit.remote(), name -> note(name, names.apply(name), unknown));
        synchronized (this) {
            boolean forgotten = visit != current && !left.contains(visit);
            if (forgotten || config.allowedServers() != servers) {
                return;
            }
            visit.judged(named ? Visit.Access.ALLOWED
                    : unknown.isEmpty() ? Visit.Access.NOT_LISTED
                    : Visit.Access.NAME_UNKNOWN);
        }
        if (!named && !unknown.isEmpty()) {
            LOGGER.warn("No address was found for {} in allowed-servers", unknown);
        }
    }

    private static List<InetAddress> note(String name, List<InetAddress> found, List<String> missing) {
        if (found.isEmpty()) {
            missing.add(name);
        }
        return found;
    }

    private Stamp stamp() {
        try {
            BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
            return new Stamp(attributes.lastModifiedTime(), attributes.size());
        } catch (IOException missing) {
            return null;
        }
    }
}
