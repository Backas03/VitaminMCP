package moe.vitamin.minecraft.mcp.contract.client;

public record ActTarget(
        String block, String face, String entity, String entityType, Integer slot, String widget) {
}
