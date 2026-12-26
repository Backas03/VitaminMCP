package moe.vitamin.minecraft.mcp.testkit;

import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;

public interface ClientSteps {

    String screenshot(String client, ScreenshotRequest request);

    String waitFor(String client, WaitRequest request);

    String evidence(long sinceEpochMillis);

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
            public String evidence(long sinceEpochMillis) {
                return "";
            }
        };
    }
}
