package moe.vitamin.minecraft.mcp.client.access;

import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;

public record Place(
        ClientPhase phase, long visitNumber, String typed, Visit visit, ClientHello.Player profile) {

    public static final Place STARTING = new Place(ClientPhase.TITLE, 0, null, null, null);

    private static final int DEFAULT_PORT = 25565;

    public enum ScreenKind { MENU, CONNECTING, DISCONNECTED, OTHER }

    public record Link(
            boolean memory,
            boolean open,
            ClientPhase phase,
            String typed,
            Visit visit,
            ClientHello.Player profile) {
    }

    public static Place of(
            ScreenKind screen, boolean inWorld, boolean integratedServer, long visitNumber, Link link) {
        ClientPhase phase = phase(screen, inWorld, integratedServer, link);
        if (phase == ClientPhase.TITLE || phase == ClientPhase.SINGLEPLAYER || link == null || link.visit() == null) {
            return new Place(phase, visitNumber, null, null, null);
        }
        return new Place(phase, visitNumber, link.typed(), link.visit(), link.profile());
    }

    public static String typed(String host, int port) {
        String bracketed = host.indexOf(':') < 0 ? host : "[" + host + "]";
        return port == DEFAULT_PORT ? bracketed : bracketed + ":" + port;
    }

    private static ClientPhase phase(ScreenKind screen, boolean inWorld, boolean integratedServer, Link link) {
        if (screen == ScreenKind.DISCONNECTED) {
            return ClientPhase.DISCONNECTED;
        }
        if (screen == ScreenKind.MENU) {
            return ClientPhase.TITLE;
        }
        if (link == null && screen == ScreenKind.CONNECTING) {
            return ClientPhase.CONNECTING;
        }
        if (link == null || link.memory() || integratedServer) {
            return inWorld || integratedServer ? ClientPhase.SINGLEPLAYER : ClientPhase.TITLE;
        }
        return link.open() || inWorld || screen == ScreenKind.CONNECTING ? link.phase() : ClientPhase.TITLE;
    }

    public boolean allowed() {
        return visit != null && visit.access() == Visit.Access.ALLOWED;
    }

    public ClientHello.Server server() {
        boolean onServer = visit != null || phase == ClientPhase.CONFIGURATION || phase == ClientPhase.PLAY;
        if (!onServer) {
            return null;
        }
        return allowed() ? new ClientHello.Server(typed, visit.address(), true) : ClientHello.Server.notAllowed();
    }

    public ClientHello.Player player() {
        return allowed() && phase != ClientPhase.CONNECTING ? profile : null;
    }
}
