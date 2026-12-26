package moe.vitamin.minecraft.mcp.contract.client;

public record ActRelease(String holder) {

    public ActRelease {
        ActRequest.requireHolder(holder);
    }
}
