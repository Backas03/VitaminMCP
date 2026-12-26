package moe.vitamin.minecraft.mcp.client.capture;

import java.util.List;

public record Check(List<String> waitingFor, boolean hopeless) {
}
