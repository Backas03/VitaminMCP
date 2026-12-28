package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.time.Duration;
import java.util.List;
import java.util.Map;

record PackBetweenSteps(Mcp mcp, String session, String player, Transport server, PackHost host,
        Scene.Patience patience) {

    static final String CHECK = "packSentInsideACallIsWaitedForBeforeTheNextCommand";
    static final String VERSION = "1.21.8";
    static final String NEWER = "/newer.zip";
    static final String MARK = "pack-waited-for";
    static final int WAIT_MILLIS = 40_000;

    private static final String BLOCK = "0 190 0";
    private static final int BLOCK_FIRES_WITHIN_TICKS = 5;
    private static final int HELD_TICKS = 40;
    private static final String LOADED = "successfully_loaded";

    void run() {
        requireOnly(host.url(), "before the call");
        String newer = host.url(NEWER);
        server.run(List.of("op " + player));
        host.hold();
        try {
            Mcp.Pending call = mcp.begin(ActCalls.TOOL, ActCalls.arguments(session, List.of(
                    ActCalls.command("/setblock " + BLOCK + " minecraft:command_block{auto:1b,Command:\"vmcppack "
                            + player + " false " + newer + "\"}"),
                    ActCalls.waitTicks(BLOCK_FIRES_WITHIN_TICKS),
                    ActCalls.packLoaded(WAIT_MILLIS),
                    ActCalls.command("/tag @s add " + MARK))));
            Await.until("the game to ask for the new pack", patience.answers(), () -> {
                boolean asked = host.requests().stream().anyMatch(request -> request.startsWith(NEWER));
                require(asked || !call.done(), "the call ended before the game asked for the new pack: "
                        + (call.done() ? call.await().text() : ""));
                return asked ? true : null;
            });
            server.awaitTicks(HELD_TICKS);
            require(!marked(Duration.ZERO), "the command after the wait ran while the new pack was still downloading");
            require(!call.done(), "the call ended while the new pack was still downloading: "
                    + (call.done() ? call.await().text() : ""));
            host.release();
            Mcp.Reply reply = call.await();
            require(!reply.error(), "the call failed once the new pack had arrived: " + reply.text());
            require(marked(patience.answers()), "the command after the wait never reached the server");
            requireOnly(newer, "after the call");
        } finally {
            host.release();
            server.run(List.of("deop " + player, "setblock " + BLOCK + " minecraft:air"));
        }
    }

    private boolean marked(Duration within) {
        return server.reaches("entity @a[name=" + player + ",tag=" + MARK + "]", within);
    }

    private void requireOnly(String url, String when) {
        List<Map<String, Object>> packs = Json.array(new Inspector(mcp, session).diagnostics().get("packs")).stream()
                .map(Json::object).toList();
        require(packs.size() == 1 && url.equals(packs.getFirst().get("url"))
                        && LOADED.equals(packs.getFirst().get("status")),
                when + " expected only " + url + ", " + LOADED + ", in 'packs': " + Json.write(packs));
    }
}
