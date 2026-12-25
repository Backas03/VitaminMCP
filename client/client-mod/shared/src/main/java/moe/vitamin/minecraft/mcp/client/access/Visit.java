package moe.vitamin.minecraft.mcp.client.access;

import java.net.InetSocketAddress;

public final class Visit {

    public enum Access { ALLOWED, NOT_LISTED, LOOKING_UP, NAME_UNKNOWN }

    private final InetSocketAddress remote;

    private volatile Access access;

    public Visit(InetSocketAddress remote) {
        this.remote = remote;
        this.access = Access.NOT_LISTED;
    }

    public Access access() {
        return access;
    }

    public InetSocketAddress remote() {
        return remote;
    }

    public String address() {
        return AllowedServers.entryFor(remote);
    }

    void judged(Access verdict) {
        access = verdict;
    }
}
