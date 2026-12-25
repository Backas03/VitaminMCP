package moe.vitamin.minecraft.mcp.client.game;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.access.ServerAccess;
import moe.vitamin.minecraft.mcp.client.access.Visit;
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

    private volatile String typed;
    private volatile Link current;

    public ServerLink(Path configFile) {
        this.access = new ServerAccess(configFile, ServerLink::lookUp,
                task -> Thread.ofPlatform().daemon().name("VitaminMCP-client-names").start(task));
    }

    public ServerAccess access() {
        return access;
    }

    public void connecting(String host, int port) {
        typed = Place.typed(host, port);
        current = null;
    }

    public void opened(Connection connection) {
        current = new Link(connection, typed);
        typed = null;
    }

    public boolean onAllowedServer() {
        Link link = current;
        return link != null && link.visit != null && link.visit.access() == Visit.Access.ALLOWED
                && link.connection.isConnected();
    }

    public ClientPacketListener playing() {
        Link link = current;
        return link != null && link.connection.getPacketListener() instanceof ClientPacketListener listener
                ? listener
                : null;
    }

    public Place look() {
        Minecraft minecraft = Minecraft.getInstance();
        Place.ScreenKind screen = kind(minecraft.screen);
        Link link = current;
        if (link != null) {
            follow(link);
        }
        if (link != null && screen == Place.ScreenKind.MENU && !link.connection.isConnected()) {
            current = null;
            link = null;
        }
        return Place.of(screen, minecraft.level != null, minecraft.hasSingleplayerServer(),
                link == null ? null : link.describe());
    }

    private void follow(Link link) {
        PacketListener listener = link.connection.getPacketListener();
        if (listener != link.listener) {
            link.listener = listener;
            if (listener instanceof ClientPacketListener play) {
                link.profile = PlayProtocol.player(play.getLocalGameProfile());
            } else if (listener instanceof ClientConfigurationPacketListenerImpl configuration) {
                link.profile = PlayProtocol.player(
                        ((ConfigurationProfileAccessor) configuration).vitaminmcp$localGameProfile());
            }
        }
        if (link.visit == null && link.connection.getRemoteAddress() instanceof InetSocketAddress remote) {
            link.visit = access.enter(((DialedConnection) link.connection).vitaminmcp$dialed(), remote);
        }
    }

    private static List<InetAddress> lookUp(String host) {
        try {
            return List.of(InetAddress.getAllByName(host));
        } catch (UnknownHostException unknown) {
            return List.of();
        }
    }

    private static Place.ScreenKind kind(Screen screen) {
        return switch (screen) {
            case TitleScreen ignored -> Place.ScreenKind.MENU;
            case JoinMultiplayerScreen ignored -> Place.ScreenKind.MENU;
            case ConnectScreen ignored -> Place.ScreenKind.CONNECTING;
            case ServerReconfigScreen ignored -> Place.ScreenKind.CONNECTING;
            case DisconnectedScreen ignored -> Place.ScreenKind.DISCONNECTED;
            case null, default -> Place.ScreenKind.OTHER;
        };
    }

    private static final class Link {
        private final Connection connection;
        private final String typed;
        private volatile Visit visit;
        private PacketListener listener;
        private ClientHello.Player profile;

        private Link(Connection connection, String typed) {
            this.connection = connection;
            this.typed = typed;
        }

        private Place.Link describe() {
            return new Place.Link(
                    connection.isMemoryConnection(),
                    connection.isConnected(),
                    phase(),
                    typed,
                    visit,
                    profile);
        }

        private ClientPhase phase() {
            PacketListener listener = connection.getPacketListener();
            return listener == null ? ClientPhase.CONNECTING : switch (listener.protocol()) {
                case PLAY -> ClientPhase.PLAY;
                case CONFIGURATION -> ClientPhase.CONFIGURATION;
                default -> ClientPhase.CONNECTING;
            };
        }
    }
}
