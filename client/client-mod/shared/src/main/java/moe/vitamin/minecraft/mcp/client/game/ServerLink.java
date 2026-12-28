package moe.vitamin.minecraft.mcp.client.game;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import moe.vitamin.minecraft.mcp.client.access.AllowedServers;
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

    private volatile ServerWay way;

    public ServerLink(Path configFile, ServerAccess.Reader reader) {
        this.access = new ServerAccess(configFile, reader, AllowedServers::lookUp,
                task -> Thread.ofPlatform().daemon().name("VitaminMCP-client-names").start(task));
        this.whereabouts = new Whereabouts<>(access);
    }

    public ServerAccess access() {
        return access;
    }

    public void connecting(ServerWay to) {
        way = to;
        whereabouts.connecting(to.host(), to.port());
    }

    public void opened(Connection connection) {
        whereabouts.opened(new GameConnection(connection, way));
        way = null;
    }

    public Rejoin.Trip trip() {
        GameConnection wire = whereabouts.wire();
        return wire == null
                ? new Rejoin.Trip(null, false, Rejoin.Cause.UNREACHED)
                : new Rejoin.Trip(wire.way, wire.play() != null, wire.cause());
    }

    public void configurationStarted() {
        whereabouts.configurationStarted();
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

    public static Place.ScreenKind kind(Screen screen) {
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
        private final ServerWay way;
        private PacketListener listener;
        private ClientHello.Player profile;

        private GameConnection(Connection connection, ServerWay way) {
            this.connection = connection;
            this.way = way;
        }

        private Rejoin.Cause cause() {
            boolean open = connection.isConnected();
            Rejoin.Cause cause = ((EndedConnection) connection).vitaminmcp$cause();
            return cause != null ? cause : open ? Rejoin.Cause.LEFT : Rejoin.Cause.UNKNOWN;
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
