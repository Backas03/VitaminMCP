package moe.vitamin.minecraft.mcp.client.access;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;

public final class Whereabouts<W extends Whereabouts.Wire> {

    public interface Wire {

        boolean memory();

        boolean open();

        ClientPhase phase();

        Object play();

        InetSocketAddress dialed();

        SocketAddress remote();

        ClientHello.Player profile();
    }

    private final ServerAccess access;
    private final AtomicLong visits = new AtomicLong();

    private volatile String typed;
    private volatile Link<W> current;

    public Whereabouts(ServerAccess access) {
        this.access = access;
    }

    public void connecting(String host, int port) {
        visits.incrementAndGet();
        typed = Place.typed(host, port);
        current = null;
    }

    public void opened(W wire) {
        String address = typed;
        if (address == null) {
            visits.incrementAndGet();
        }
        current = new Link<>(wire, address);
        typed = null;
    }

    public void configurationStarted() {
        Link<W> link = current;
        if (link != null && link.configuring.getAndSet(true)) {
            visits.incrementAndGet();
        }
    }

    public W wire() {
        Link<W> link = current;
        return link == null ? null : link.wire;
    }

    public boolean onAllowedServer() {
        Link<W> link = current;
        return link != null && link.visit != null && link.visit.access() == Visit.Access.ALLOWED && link.wire.open();
    }

    public Stay stay() {
        long number = visits.get();
        Link<W> link = current;
        return new Stay(number, link == null ? null : link.visit, link == null);
    }

    public Place look(Place.ScreenKind screen, boolean inWorld, boolean integratedServer) {
        Link<W> link = current;
        if (link != null && link.visit == null && link.wire.remote() instanceof InetSocketAddress remote) {
            link.visit = access.enter(link.wire.dialed(), remote);
        }
        if (link != null && screen == Place.ScreenKind.MENU && !link.wire.open()) {
            current = null;
            link = null;
        }
        if (link != null && link.entersPlay()) {
            visits.incrementAndGet();
        }
        return Place.of(screen, inWorld, integratedServer, visits.get(), link == null ? null : link.describe());
    }

    private static final class Link<W extends Wire> {
        private final W wire;
        private final String typed;
        private final AtomicBoolean configuring = new AtomicBoolean();
        private volatile Visit visit;
        private Object play;

        private Link(W wire, String typed) {
            this.wire = wire;
            this.typed = typed;
        }

        private boolean entersPlay() {
            Object now = wire.play();
            if (now == null || now == play) {
                return false;
            }
            play = now;
            configuring.set(false);
            return true;
        }

        private Place.Link describe() {
            return new Place.Link(wire.memory(), wire.open(), wire.phase(), typed, visit, wire.profile());
        }
    }
}
