package moe.vitamin.minecraft.mcp.client.access;

import java.net.InetSocketAddress;

public final class Visit {

    public enum Access { ALLOWED, NOT_LISTED, LOOKING_UP, NAME_UNKNOWN, LIST_UNREADABLE, RELAYED }

    private final InetSocketAddress dialed;
    private final InetSocketAddress remote;

    private volatile Access access;

    public Visit(InetSocketAddress dialed, InetSocketAddress remote) {
        this.dialed = dialed;
        this.remote = remote;
        this.access = direct(dialed, remote) ? Access.NOT_LISTED : Access.RELAYED;
    }

    private static boolean direct(InetSocketAddress dialed, InetSocketAddress remote) {
        return dialed != null
                && remote.getAddress() != null
                && remote.getAddress().equals(dialed.getAddress())
                && remote.getPort() == dialed.getPort();
    }

    public Access access() {
        return access;
    }

    public InetSocketAddress dialed() {
        return dialed;
    }

    public InetSocketAddress remote() {
        return remote;
    }

    public String address() {
        return AllowedServers.entryFor(remote);
    }

    void judged(Access verdict) {
        if (access != Access.RELAYED) {
            access = verdict;
        }
    }
}
