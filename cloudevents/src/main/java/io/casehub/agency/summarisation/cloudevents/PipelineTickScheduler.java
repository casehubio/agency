package io.casehub.agency.summarisation.cloudevents;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class PipelineTickScheduler {

    private static final System.Logger LOG             = System.getLogger(PipelineTickScheduler.class.getName());
    private static final long          TICK_TIMEOUT_MS = 30_000;

    private final    List<io.casehub.agency.summarisation.Tickable> tickables;
    private final    long                                           intervalMs;
    private volatile ScheduledExecutorService                       executor;

    public PipelineTickScheduler(List<io.casehub.agency.summarisation.Tickable> tickables, long intervalMs) {
        if (intervalMs <= 0) {
            throw new IllegalArgumentException("intervalMs must be positive: " + intervalMs);
        }
        this.tickables  = List.copyOf(Objects.requireNonNull(tickables));
        this.intervalMs = intervalMs;
    }

    public void start() {
        if (executor != null) {
            throw new IllegalStateException("Scheduler already started");
        }
        var exec = Executors.newSingleThreadScheduledExecutor(r -> {
            var t = new Thread(r, "summarisation-tick");
            t.setDaemon(true);
            return t;
        });
        try {
            exec.scheduleAtFixedRate(this::tickAll, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
            this.executor = exec;
        } catch (RuntimeException e) {
            exec.shutdownNow();
            throw e;
        }
    }

    public void stop() {
        var exec = this.executor;
        if (exec == null) {return;}
        this.executor = null;
        exec.shutdown();
        try {
            if (exec.awaitTermination(5, TimeUnit.SECONDS)) {
                flushAll();
            } else {
                LOG.log(System.Logger.Level.WARNING,
                        "Tick scheduler did not terminate within timeout, skipping flush");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void tickAll() {
        long now = System.currentTimeMillis();
        for (var tickable : tickables) {
            try {
                tickable.tick(now)
                        .toCompletableFuture()
                        .orTimeout(TICK_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        .join();
            } catch (Exception e) {
                LOG.log(System.Logger.Level.WARNING, "Tick failed", e);
            }
        }
    }

    private void flushAll() {
        for (var tickable : tickables) {
            try {
                tickable.flush()
                        .toCompletableFuture()
                        .orTimeout(TICK_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        .join();
            } catch (Exception e) {
                LOG.log(System.Logger.Level.WARNING, "Flush failed", e);
            }
        }
    }
}
