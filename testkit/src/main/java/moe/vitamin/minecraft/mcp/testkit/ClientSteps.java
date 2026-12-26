package moe.vitamin.minecraft.mcp.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;

public interface ClientSteps {

    record Acted(String detail, String player) {
    }

    String screenshot(String client, ScreenshotRequest request);

    String waitFor(String client, WaitRequest request);

    Acted act(String client, JsonNode step);

    String evidence(long sinceEpochMillis);

    void release();

    static ClientSteps unavailable(String reason) {
        return new ClientSteps() {
            @Override
            public String screenshot(String client, ScreenshotRequest request) {
                throw new IllegalStateException(reason);
            }

            @Override
            public String waitFor(String client, WaitRequest request) {
                throw new IllegalStateException(reason);
            }

            @Override
            public Acted act(String client, JsonNode step) {
                throw new IllegalStateException(reason);
            }

            @Override
            public String evidence(long sinceEpochMillis) {
                return "";
            }

            @Override
            public void release() {
            }
        };
    }
}
