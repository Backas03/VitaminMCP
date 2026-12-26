package moe.vitamin.minecraft.mcp.client.access;

import java.net.InetAddress;
import java.net.InetSocketAddress;

public final class Visits {

    private Visits() {
    }

    public static Visit judged(Visit.Access access) {
        InetSocketAddress server = new InetSocketAddress(InetAddress.getLoopbackAddress(), 25565);
        Visit visit = new Visit(server, server);
        visit.judged(access);
        return visit;
    }

    public static void judge(Visit visit, Visit.Access access) {
        visit.judged(access);
    }

    public static Stay on(long number, Visit.Access access) {
        return new Stay(number, judged(access), false);
    }
}
