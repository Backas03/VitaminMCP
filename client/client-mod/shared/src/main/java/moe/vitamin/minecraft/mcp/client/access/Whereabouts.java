package moe.vitamin.minecraft.mcp.client.access;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;

public final class Whereabouts<W extends Whereabouts.Wire> {

    public interface Wire {

        boolean memory();

        boolean open();

        ClientPhase phase();

        InetSocketAddress dialed();

        SocketAddress remote();

        ClientHello.Player profile();
    }

    private final ServerAccess access;

    private volatile String typed;
    private volatile Link<W> current;

    public Whereabouts(ServerAccess access) {
        this.access = access;
    }

    public void connecting(String host, int port) {
        typed = Place.typed(host, port);
        current = null;
    }

    public void opened(W wire) {
        current = new Link<>(wire, typed);
        typed = null;
    }

    public W wire() {
        Link<W> link = current;
        return link == null ? null : link.wire;
    }

    public boolean onAllowedServer() {
        Link<W> link = current;
        return link != null && link.visit != null && link.visit.access() == Visit.Access.ALLOWED && link.wire.open();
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
        return Place.of(screen, inWorld, integratedServer, link == null ? null : link.describe());
    }

    private static final class Link<W extends Wire> {
        private final W wire;
        private final String typed;
        private volatile Visit visit;

        private Link(W wire, String typed) {
            this.wire = wire;
            this.typed = typed;
        }

        private Place.Link describe() {
            return new Place.Link(wire.memory(), wire.open(), wire.phase(), typed, visit, wire.profile());
        }
    }
}
