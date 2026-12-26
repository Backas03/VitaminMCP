package moe.vitamin.minecraft.mcp.client.access;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;

public final class FakeWire implements Whereabouts.Wire {

    private final boolean memory;
    private final InetSocketAddress dialed;
    private final SocketAddress remote;

    public boolean open = true;
    public ClientPhase phase = ClientPhase.PLAY;
    public Object play = new Object();
    public ClientHello.Player profile;

    public FakeWire(InetSocketAddress dialed, SocketAddress remote) {
        this(false, dialed, remote);
    }

    private FakeWire(boolean memory, InetSocketAddress dialed, SocketAddress remote) {
        this.memory = memory;
        this.dialed = dialed;
        this.remote = remote;
    }

    static FakeWire inMemory() {
        return new FakeWire(true, null, new SocketAddress() {
            private static final long serialVersionUID = 1L;
        });
    }

    @Override
    public boolean memory() {
        return memory;
    }

    @Override
    public boolean open() {
        return open;
    }

    @Override
    public ClientPhase phase() {
        return phase;
    }

    @Override
    public Object play() {
        return phase == ClientPhase.PLAY ? play : null;
    }

    @Override
    public InetSocketAddress dialed() {
        return dialed;
    }

    @Override
    public SocketAddress remote() {
        return remote;
    }

    @Override
    public ClientHello.Player profile() {
        return profile;
    }
}
