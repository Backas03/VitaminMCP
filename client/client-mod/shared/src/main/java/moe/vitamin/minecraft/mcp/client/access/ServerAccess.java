package moe.vitamin.minecraft.mcp.client.access;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ServerAccess {

    private record Stamp(FileTime modified, long size) {
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final int NAMES_MILLIS = 1_000;

    private final Object reading = new Object();
    private final Path file;
    private final Function<String, List<InetAddress>> names;
    private final Executor lookups;

    private Stamp stamp;
    private Visit current;
    private volatile ModConfig config;
    private volatile CompletableFuture<Void> lookup = CompletableFuture.completedFuture(null);

    public ServerAccess(Path file, Function<String, List<InetAddress>> names, Executor lookups) {
        this.file = file;
        this.names = names;
        this.lookups = lookups;
        ModConfig.createIfMissing(file);
        this.stamp = stamp();
        this.config = ModConfig.load(file);
    }

    public boolean control() {
        return config.control();
    }

    public synchronized Visit enter(InetSocketAddress dialed, InetSocketAddress remote) {
        current = new Visit(dialed, remote);
        judge(current, config.allowedServers());
        return current;
    }

    public void refresh() {
        synchronized (reading) {
            Stamp now = stamp();
            if (!Objects.equals(now, stamp)) {
                stamp = now;
                apply(ModConfig.load(file));
            } else {
                retryUnknownNames();
            }
        }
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

    private synchronized void apply(ModConfig changed) {
        config = changed;
        if (current != null) {
            judge(current, changed.allowedServers());
        }
    }

    private synchronized void retryUnknownNames() {
        if (current != null && current.access() == Visit.Access.NAME_UNKNOWN) {
            judge(current, config.allowedServers());
        }
    }

    private void judge(Visit visit, AllowedServers servers) {
        lookup = CompletableFuture.completedFuture(null);
        if (visit.access() == Visit.Access.RELAYED) {
            return;
        }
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
            if (config.allowedServers() != servers) {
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
