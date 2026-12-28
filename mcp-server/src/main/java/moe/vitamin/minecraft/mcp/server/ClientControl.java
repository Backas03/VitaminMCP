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
import java.util.function.LongSupplier;
import moe.vitamin.minecraft.mcp.contract.client.ActRelease;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActResult;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.RejoinReply;
import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;
import moe.vitamin.minecraft.mcp.testkit.ClientActions;
import moe.vitamin.minecraft.mcp.testkit.ClientLink;

final class ClientControl {

    private static final int RELEASE_SECONDS = 8;
    private static final long SURELY_HELD_NANOS =
            TimeUnit.MILLISECONDS.toNanos(ActRequest.MAX_HOLD_MILLIS - 1_000);

    private final ClientLink link;
    private final LongSupplier nanos;
    private final Set<Hold> holds = new HashSet<>();
    private boolean closed;

    ClientControl(ClientLink link) {
        this(link, System::nanoTime);
    }

    ClientControl(ClientLink link, LongSupplier nanos) {
        this.link = link;
        this.nanos = nanos;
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
        private long heldFrom;

        ActResult act(ClientLink.Client client, ClientActions.Plan plan, int holdMillis) {
            ActRequest request = new ActRequest(holder, holdMillis, client.hello().visit(),
                    client.hello().in(ClientPhase.CONFIGURATION),
                    plan.width(), plan.height(), plan.inputs());
            takes(client);
            ActResult result = link.act(client, request, released);
            heldFrom = nanos.getAsLong();
            if (holdMillis == 0) {
                gaveBack(client);
            }
            return result;
        }

        void requireStillHeld() {
            if (nanos.getAsLong() - heldFrom > SURELY_HELD_NANOS) {
                throw new IllegalStateException(ClientError.CANCELLED.wire() + ": the checks after "
                        + "the wait took so long that the controls were no longer held, and the "
                        + "person may have pressed Esc since.");
            }
        }

        WaitReply waitFor(ClientLink.Client client, WaitRequest request) {
            return link.waitFor(client, request, released);
        }

        RejoinReply rejoin(
                ClientLink.Client client, long visit, String address, long serverUptimeMillis) {
            RejoinRequest request = new RejoinRequest(holder, 0, visit, address,
                    serverUptimeMillis, RejoinRequest.DEFAULT_TIMEOUT_MILLIS);
            takes(client);
            RejoinReply reply = link.rejoin(client, request, released);
            gaveBack(client);
            return reply;
        }

        private void takes(ClientLink.Client client) {
            synchronized (ClientControl.this) {
                if (closed || ended) {
                    throw new IllegalStateException(ClientError.CANCELLED.wire() + ": The call "
                            + "was cancelled before the client was asked. Nothing was pressed.");
                }
                held.put(client.handshake().instanceId(), client.handshake());
            }
        }

        private void gaveBack(ClientLink.Client client) {
            synchronized (ClientControl.this) {
                held.remove(client.handshake().instanceId());
            }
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
