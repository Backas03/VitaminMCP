package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Path;
import java.util.List;

final class DirectCamera implements Camera {

    private static final int SERVER_TICKS = 2;

    private final Spec spec;
    private final Transport transport;
    private final ClientControl client;

    DirectCamera(Spec spec, Transport transport, ClientControl client) {
        this.spec = spec;
        this.transport = transport;
        this.client = client;
    }

    @Override
    public void change(String set) {
        transport.run(spec.texts("server", "show", set));
        transport.awaitBlock(-7, 196, 4, spec.text("worldMarker", "blocks", set));
        transport.awaitTicks(SERVER_TICKS);
    }

    @Override
    public List<String> take(Path file) {
        return client.capture(file).unready();
    }
}
