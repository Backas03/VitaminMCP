package moe.vitamin.minecraft.mcp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.access.ModConfig;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import net.fabricmc.loader.api.FabricLoader;
import org.junit.jupiter.api.Test;

class ClientControlTest {

    private static final Gson JSON = new Gson();

    @Test
    void leavesAHandshakeThatLeadsToAClientOnTheTitleScreen() throws Exception {
        List<ClientHandshake> before = ClientHandshake.readAll();
        ClientControl.start(false);
        List<ClientHandshake> added = new ArrayList<>(ClientHandshake.readAll());
        added.removeAll(before);
        assertEquals(1, added.size());
        ClientHandshake handshake = added.getFirst();
        assertTrue(handshake.token().matches("[0-9a-f]{64}"));
        assertEquals(ClientWire.VERSION, handshake.wire());
        assertEquals(System.getProperty("client.minecraft.version"), handshake.minecraftVersion());

        HttpResponse<String> answer = send(handshake, "GET", ClientWire.HELLO);
        assertEquals(200, answer.statusCode());
        ClientHello hello = JSON.fromJson(answer.body(), ClientHello.class);
        assertEquals(new ClientHello(ClientWire.VERSION, handshake.instanceId(), handshake.modVersion(),
                handshake.minecraftVersion(), List.of(ClientHello.FEATURE_SCREENSHOT), ClientPhase.TITLE.wire(),
                null, null, false), hello);

        HttpResponse<String> refused = send(handshake, "POST", ClientWire.SCREENSHOT);
        assertEquals(403, refused.statusCode());
        JsonObject error = JSON.fromJson(refused.body(), JsonObject.class);
        assertEquals("server_not_allowed", error.get("error").getAsString());
        assertTrue(error.get("message").getAsString().contains(ModConfig.FILE_NAME));
        assertTrue(Files.exists(FabricLoader.getInstance().getConfigDir().resolve(ModConfig.FILE_NAME)));

        String unreachable = ClientControl.active()
                .refusal(new Place(ClientPhase.DISCONNECTED, null, null, false, null)).getMessage();
        assertTrue(unreachable.startsWith("The game could not connect to the server."), unreachable);
        assertFalse(unreachable.contains("allowed-servers"), unreachable);

        assertEquals(404, send(handshake, "GET", "/harness/state").statusCode());
        assertNull(ClientControl.active().state().screen());
    }

    private static HttpResponse<String> send(ClientHandshake handshake, String method, String path)
            throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + handshake.port() + path))
                    .header("Authorization", "Bearer " + handshake.token())
                    .method(method, HttpRequest.BodyPublishers.noBody())
                    .build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
