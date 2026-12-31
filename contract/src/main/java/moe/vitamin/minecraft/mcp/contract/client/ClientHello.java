package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;

public record ClientHello(
        int wire,
        String instanceId,
        String modVersion,
        String minecraftVersion,
        List<String> features,
        String phase,
        long visit,
        Player player,
        Server server,
        boolean control) {

    public static final String FEATURE_SCREENSHOT = "screenshot";
    public static final String FEATURE_ANNOTATE = "annotate";
    public static final String FEATURE_STATE = "state";
    public static final String FEATURE_DIAGNOSTICS = "diagnostics";
    public static final String FEATURE_WAIT = "wait";
    public static final String FEATURE_ACT = "act";
    public static final String FEATURE_ACT_JOINING = "act_joining";
    public static final String FEATURE_RESIZE = "resize";
    public static final String FEATURE_PROXY_COMMAND = "proxy_command";
    public static final String FEATURE_REJOIN = "rejoin";
    public static final String FEATURE_RECORD = "record";

    public ClientHello {
        Objects.requireNonNull(instanceId, "instanceId");
        Objects.requireNonNull(phase, "phase");
        features = features == null ? List.of() : List.copyOf(features);
    }

    public boolean in(ClientPhase expected) {
        return expected.wire().equals(phase);
    }

    public record Player(String name, String uuid) {

        public Player {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(uuid, "uuid");
        }
    }

    public record Server(String typed, String connected, boolean allowed) {

        public static Server notAllowed() {
            return new Server(null, null, false);
        }
    }
}
