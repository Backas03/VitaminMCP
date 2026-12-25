package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.authlib.GameProfile;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket;

public final class PlayProtocol {

    private PlayProtocol() {
    }

    public static void continueOnGameThread(ClientboundPongResponsePacket pong, ClientPacketListener listener) {
        PacketUtils.ensureRunningOnSameThread(pong, listener, Minecraft.getInstance().packetProcessor());
    }

    static ClientHello.Player player(GameProfile profile) {
        return new ClientHello.Player(profile.name(), profile.id().toString());
    }
}
