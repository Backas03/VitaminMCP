package moe.vitamin.minecraft.mcp.client.control;

import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;

final class RejoinBody {

    private RejoinBody() {
    }

    static RejoinRequest parse(String body) {
        JsonFields fields = new JsonFields(ScreenshotBody.fields(body));
        String holder = fields.text("holder");
        int holdMillis = fields.whole("holdMillis", 0);
        long visit = fields.count("visit");
        String address = fields.text("address");
        long serverUptimeMillis = fields.count("serverUptimeMillis");
        int timeoutMillis = fields.whole("timeoutMillis", RejoinRequest.DEFAULT_TIMEOUT_MILLIS);
        fields.noOthers();
        try {
            return new RejoinRequest(holder, holdMillis, visit, address, serverUptimeMillis, timeoutMillis);
        } catch (IllegalArgumentException wrong) {
            throw Refusal.badRequest(wrong.getMessage());
        }
    }
}
