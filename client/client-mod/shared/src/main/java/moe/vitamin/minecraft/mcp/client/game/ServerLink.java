package moe.vitamin.minecraft.mcp.client.game;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.access.ServerAccess;
import moe.vitamin.minecraft.mcp.client.access.Stay;
import moe.vitamin.minecraft.mcp.client.access.Whereabouts;
import moe.vitamin.minecraft.mcp.client.mixin.ConfigurationProfileAccessor;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerReconfigScreen;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;

public final class ServerLink {

    private final ServerAccess access;
    private final Whereabouts<GameConnection> whereabouts;

    public ServerLink(Path configFile) {
        this.access = new ServerAccess(configFile, ServerLink::lookUp,
                task -> Thread.ofPlatform().daemon().name("VitaminMCP-client-names").start(task));
        this.whereabouts = new Whereabouts<>(access);
    }

    public ServerAccess access() {
        return access;
    }

    public void connecting(String host, int port) {
        whereabouts.connecting(host, port);
    }

    public void opened(Connection connection) {
        whereabouts.opened(new GameConnection(connection));
    }

    public boolean onAllowedServer() {
        return whereabouts.onAllowedServer();
    }

    public Stay stay() {
        return whereabouts.stay();
    }

    public Connection connection() {
        GameConnection wire = whereabouts.wire();
        return wire == null ? null : wire.connection;
    }

    public ClientPacketListener playing() {
        GameConnection wire = whereabouts.wire();
        return wire == null ? null : wire.play();
    }

    public Place look() {
        Minecraft minecraft = Minecraft.getInstance();
        return whereabouts.look(kind(minecraft.screen), minecraft.level != null, minecraft.hasSingleplayerServer());
    }

    private static List<InetAddress> lookUp(String host) {
        try {
            return List.of(InetAddress.getAllByName(host));
        } catch (UnknownHostException unknown) {
            return List.of();
        }
    }

    static Place.ScreenKind kind(Screen screen) {
        if (GameWindow.asksForAnAddress(screen)) {
            return Place.ScreenKind.MENU;
        }
        return switch (screen) {
            case TitleScreen ignored -> Place.ScreenKind.MENU;
            case JoinMultiplayerScreen ignored -> Place.ScreenKind.MENU;
            case ConnectScreen ignored -> Place.ScreenKind.CONNECTING;
            case ServerReconfigScreen ignored -> Place.ScreenKind.CONNECTING;
            case DisconnectedScreen ignored -> Place.ScreenKind.DISCONNECTED;
            case null, default -> Place.ScreenKind.OTHER;
        };
    }

    private static final class GameConnection implements Whereabouts.Wire {
        private final Connection connection;
        private PacketListener listener;
        private ClientHello.Player profile;

        private GameConnection(Connection connection) {
            this.connection = connection;
        }

        @Override
        public boolean memory() {
            return connection.isMemoryConnection();
        }

        @Override
        public boolean open() {
            return connection.isConnected();
        }

        @Override
        public ClientPhase phase() {
            PacketListener now = connection.getPacketListener();
            return now == null ? ClientPhase.CONNECTING : switch (now.protocol()) {
                case PLAY -> ClientPhase.PLAY;
                case CONFIGURATION -> ClientPhase.CONFIGURATION;
                default -> ClientPhase.CONNECTING;
            };
        }

        @Override
        public ClientPacketListener play() {
            return connection.getPacketListener() instanceof ClientPacketListener play ? play : null;
        }

        @Override
        public InetSocketAddress dialed() {
            return ((DialedConnection) connection).vitaminmcp$dialed();
        }

        @Override
        public SocketAddress remote() {
            return connection.getRemoteAddress();
        }

        @Override
        public ClientHello.Player profile() {
            PacketListener now = connection.getPacketListener();
            if (now != listener) {
                listener = now;
                if (now instanceof ClientPacketListener play) {
                    profile = PlayProtocol.player(play.getLocalGameProfile());
                } else if (now instanceof ClientConfigurationPacketListenerImpl configuration) {
                    profile = PlayProtocol.player(
                            ((ConfigurationProfileAccessor) configuration).vitaminmcp$localGameProfile());
                }
            }
            return profile;
        }
    }
}
