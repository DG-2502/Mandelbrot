package dg.fractal;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

final class RenderThrottle implements AutoCloseable {
    private final Object lock = new Object();
    private final Runnable action;
    private final long delayMillis;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "fractal-render-throttle");
        thread.setDaemon(true);
        return thread;
    });
    private ScheduledFuture<?> pending;
    private boolean closed;

    RenderThrottle(Runnable action, long delayMillis) {
        this.action = action;
        this.delayMillis = delayMillis;
    }

    void request() {
        synchronized (lock) {
            if (!closed && (pending == null || pending.isDone())) {
                pending = scheduler.schedule(this::fire, delayMillis, TimeUnit.MILLISECONDS);
            }
        }
    }

    private void fire() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            pending = null;
        }
        action.run();
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            if (pending != null) {
                pending.cancel(false);
            }
        }
        scheduler.shutdownNow();
    }
}