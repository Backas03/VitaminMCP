package moe.vitamin.minecraft.mcp.smoke;

final class ServerLines {

    static final String FAULT = "Internal Exception: io.netty.handler.codec.EncoderException: Pipeline has no outbound "
            + "protocol configured, can't process packet "
            + "net.minecraft.network.protocol.common.ClientboundKeepAlivePacket@2a8f978e";

    private ServerLines() {
    }

    static String stalls(String player) {
        return lost(player, FAULT);
    }

    static String lost(String player, String reason) {
        return "[13:59:35 INFO]: " + player + " lost connection: " + reason;
    }

    static String arrives(String player) {
        return "[14:39:31 INFO]: " + player + "[/127.0.0.1:49211] logged in with entity id 21 at "
                + "([world]-0.5, -60.0, -2.5)";
    }
}
