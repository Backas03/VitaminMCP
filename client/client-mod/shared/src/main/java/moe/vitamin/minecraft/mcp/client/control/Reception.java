package moe.vitamin.minecraft.mcp.client.control;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class Reception implements Executor {

    private final int most;
    private final ThreadPoolExecutor threads;
    private final Set<Thread> strangers = new LinkedHashSet<>();
    private final Set<Thread> sentAway = new HashSet<>();

    private int present;

    Reception(int most, ThreadFactory factory) {
        this.most = most;
        threads = new ThreadPoolExecutor(most, most, 1, TimeUnit.MINUTES, new LinkedBlockingQueue<>(), factory);
        threads.allowCoreThreadTimeOut(true);
    }

    @Override
    public void execute(Runnable request) {
        arrived();
        threads.execute(() -> {
            started();
            try {
                request.run();
            } finally {
                left();
            }
        });
    }

    synchronized boolean letIn() {
        strangers.remove(Thread.currentThread());
        return !sentAway.contains(Thread.currentThread());
    }

    void close() {
        threads.shutdownNow();
    }

    private synchronized void arrived() {
        present++;
        makeRoom();
    }

    private synchronized void started() {
        strangers.add(Thread.currentThread());
        makeRoom();
    }

    private synchronized void left() {
        strangers.remove(Thread.currentThread());
        if (!sentAway.remove(Thread.currentThread())) {
            present--;
        }
        Thread.interrupted();
    }

    private void makeRoom() {
        Iterator<Thread> oldestFirst = strangers.iterator();
        while (present > most && oldestFirst.hasNext()) {
            Thread stranger = oldestFirst.next();
            oldestFirst.remove();
            sentAway.add(stranger);
            stranger.interrupt();
            present--;
        }
    }
}
