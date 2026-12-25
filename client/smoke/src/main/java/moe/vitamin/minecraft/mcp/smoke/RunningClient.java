package moe.vitamin.minecraft.mcp.smoke;

import java.util.concurrent.TimeUnit;

final class RunningClient implements AutoCloseable {

    private final ClientControl control;
    private final String instanceId;
    private final Process process;

    RunningClient(ClientControl control, String instanceId, Process process) {
        this.control = control;
        this.instanceId = instanceId;
        this.process = process;
    }

    ClientControl control() {
        return control;
    }

    String instanceId() {
        return instanceId;
    }

    Process process() {
        return process;
    }

    boolean alive() {
        return process == null || process.isAlive();
    }

    @Override
    public void close() {
        boolean asked = false;
        try {
            control.quit();
            asked = true;
        } catch (SmokeException e) {
            System.err.println("smoke: " + e.getMessage());
        }
        control.close();
        if (process != null) {
            stop(process, asked ? 2 : 0);
        }
    }

    static void stop(Process process, int minutes) {
        try {
            if (!process.waitFor(minutes, TimeUnit.MINUTES)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
