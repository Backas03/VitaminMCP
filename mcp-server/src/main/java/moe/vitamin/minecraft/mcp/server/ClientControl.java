package moe.vitamin.minecraft.mcp.server;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.contract.client.ActRelease;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActResult;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.testkit.ClientActions;
import moe.vitamin.minecraft.mcp.testkit.ClientLink;

final class ClientControl {

    private static final int RELEASE_SECONDS = 8;

    private final ClientLink link;
    private final Set<Hold> holds = new HashSet<>();
    private boolean closed;

    ClientControl(ClientLink link) {
        this.link = link;
    }

    Hold open(Call call) {
        Hold hold = new Hold();
        synchronized (this) {
            holds.add(hold);
        }
        call.onCancel(hold::stop);
        return hold;
    }

    CompletableFuture<Void> stop() {
        List<Hold> open;
        synchronized (this) {
            closed = true;
            open = List.copyOf(holds);
        }
        return all(open.stream().map(Hold::stop).toList());
    }

    private static CompletableFuture<Void> all(List<CompletableFuture<Void>> each) {
        return CompletableFuture.allOf(each.toArray(CompletableFuture[]::new));
    }

    final class Hold implements AutoCloseable {

        private final String holder = UUID.randomUUID().toString();
        private final Map<String, ClientHandshake> held = new LinkedHashMap<>();
        private final CompletableFuture<Void> released = new CompletableFuture<>();
        private boolean ended;

        ActResult act(ClientLink.Client client, ClientActions.Plan plan, int holdMillis) {
            ActRequest request = new ActRequest(holder, holdMillis, client.hello().visit(),
                    client.hello().in(ClientPhase.CONFIGURATION),
                    plan.width(), plan.height(), plan.inputs());
            String id = client.handshake().instanceId();
            synchronized (ClientControl.this) {
                if (closed || ended) {
                    throw new IllegalStateException(ClientError.CANCELLED.wire() + ": The call "
                            + "was cancelled before the client was asked. Nothing was pressed.");
                }
                held.put(id, client.handshake());
            }
            ActResult result = link.act(client, request, released);
            if (holdMillis == 0) {
                synchronized (ClientControl.this) {
                    held.remove(id);
                }
            }
            return result;
        }

        CompletableFuture<Void> stop() {
            List<ClientHandshake> clients;
            synchronized (ClientControl.this) {
                if (ended) {
                    return released;
                }
                ended = true;
                clients = List.copyOf(held.values());
            }
            List<CompletableFuture<Void>> releases = new ArrayList<>();
            clients.forEach(client -> releases.add(
                    link.release(client, new ActRelease(holder)).exceptionally(failure -> {
                        System.err.println("VitaminMCP could not give back the controls of client "
                                + client.instanceId() + ": " + failure);
                        return null;
                    })));
            all(releases).completeOnTimeout(null, RELEASE_SECONDS, TimeUnit.SECONDS)
                    .thenRun(() -> released.complete(null));
            return released;
        }

        @Override
        public void close() {
            stop().join();
            synchronized (ClientControl.this) {
                holds.remove(this);
            }
        }
    }
}
