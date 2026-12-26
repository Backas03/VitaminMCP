package moe.vitamin.minecraft.mcp.client.input;

import java.util.concurrent.CompletableFuture;

final class SlotPause {

    static final int TICKS = 2;

    private CompletableFuture<Boolean> answer;
    private int ticks;

    void clicked(CompletableFuture<Boolean> answer) {
        this.answer = answer;
        ticks = 0;
    }

    void tick() {
        if (answer == null || !answer.isDone()) {
            return;
        }
        ticks++;
        if (ticks >= TICKS || answer.isCompletedExceptionally() || !answer.join()) {
            answer = null;
        }
    }

    boolean over() {
        return answer == null;
    }
}
