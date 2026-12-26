package moe.vitamin.minecraft.mcp.server;

final class Call {

    private boolean cancelled;
    private Runnable stop = () -> { };

    synchronized boolean cancelled() {
        return cancelled;
    }

    void onCancel(Runnable stop) {
        synchronized (this) {
            if (!cancelled) {
                this.stop = stop;
                return;
            }
        }
        stop.run();
    }

    void cancel() {
        Runnable stopping;
        synchronized (this) {
            if (cancelled) {
                return;
            }
            cancelled = true;
            stopping = stop;
        }
        stopping.run();
    }
}
