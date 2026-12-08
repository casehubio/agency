package io.casehub.agency.orchestration.multiswarm;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class CoordinationBus<S> implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(CoordinationBus.class.getName());

    public interface Subscription {
        void cancel();
    }

    private record SubscriptionEntry<S>(UUID id, Predicate<S> filter, Consumer<S> callback) {}

    private final ConcurrentHashMap<UUID, SubscriptionEntry<S>> subscriptions = new ConcurrentHashMap<>();
    private final Object[] ringBuffer;
    private long writeIndex;
    private int count;
    private final int capacity;
    private final ExecutorService executor;
    private volatile boolean closed;

    public CoordinationBus(int replayCapacity) {
        if (replayCapacity < 0) throw new IllegalArgumentException("replayCapacity must be >= 0");
        this.capacity = replayCapacity;
        this.ringBuffer = new Object[Math.max(replayCapacity, 1)];
        this.executor = Executors.newSingleThreadExecutor();
    }

    public Subscription subscribe(Predicate<S> filter, Consumer<S> callback) {
        if (closed) throw new IllegalStateException("CoordinationBus is closed");
        var id = UUID.randomUUID();
        subscriptions.put(id, new SubscriptionEntry<>(id,
                Objects.requireNonNull(filter),
                Objects.requireNonNull(callback)));
        return () -> subscriptions.remove(id);
    }

    public void publish(S signal) {
        Objects.requireNonNull(signal);
        if (closed) return;
        synchronized (ringBuffer) {
            if (capacity > 0) {
                ringBuffer[(int) (writeIndex % capacity)] = signal;
                writeIndex++;
                if (count < capacity) count++;
            }
        }
        for (var sub : subscriptions.values()) {
            if (sub.filter.test(signal)) {
                try {
                    executor.submit(() -> {
                        try {
                            sub.callback.accept(signal);
                        } catch (Exception e) {
                            LOG.log(System.Logger.Level.WARNING,
                                    "CoordinationBus subscriber threw exception", e);
                        }
                    });
                } catch (java.util.concurrent.RejectedExecutionException ignored) {
                    return;
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    public List<S> replayBuffer() {
        synchronized (ringBuffer) {
            var result = new ArrayList<S>(count);
            int start = count < capacity ? 0 : (int) (writeIndex % capacity);
            for (int i = 0; i < count; i++) {
                result.add((S) ringBuffer[(start + i) % capacity]);
            }
            return result;
        }
    }

    @Override
    public void close() {
        closed = true;
        executor.close();
    }
}
