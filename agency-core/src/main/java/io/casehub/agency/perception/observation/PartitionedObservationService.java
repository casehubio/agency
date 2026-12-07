package io.casehub.agency.perception.observation;

import io.casehub.agency.summarisation.EventLevel;
import io.casehub.agency.summarisation.LevelEvent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

public class PartitionedObservationService<E, K> {

    private final ObservationRenderer<E> renderer;
    private final VisibilityPolicy<E, K> visibilityPolicy;
    private final Function<E, Long> timestampExtractor;
    private final Function<E, EventLevel> levelResolver;
    private final Function<E, String> tenancyIdExtractor;
    private final ConcurrentHashMap<String, ObserverState<E, K>> observers
            = new ConcurrentHashMap<>();

    public PartitionedObservationService(
            ObservationRenderer<E> renderer,
            VisibilityPolicy<E, K> visibilityPolicy,
            Function<E, Long> timestampExtractor,
            EventLevel eventLevel) {
        this(renderer, visibilityPolicy, timestampExtractor, e -> eventLevel, null);
    }

    public PartitionedObservationService(
            ObservationRenderer<E> renderer,
            VisibilityPolicy<E, K> visibilityPolicy,
            Function<E, Long> timestampExtractor,
            Function<E, EventLevel> levelResolver) {
        this(renderer, visibilityPolicy, timestampExtractor, levelResolver, null);
    }

    public PartitionedObservationService(
            ObservationRenderer<E> renderer,
            VisibilityPolicy<E, K> visibilityPolicy,
            Function<E, Long> timestampExtractor,
            Function<E, EventLevel> levelResolver,
            Function<E, String> tenancyIdExtractor) {
        this.renderer = renderer;
        this.visibilityPolicy = visibilityPolicy;
        this.timestampExtractor = timestampExtractor;
        this.levelResolver = levelResolver;
        this.tenancyIdExtractor = tenancyIdExtractor;
    }

    public void addObserver(String observerId, K initialPartition) {
        observers.put(observerId, new ObserverState<>(initialPartition, renderer));
    }

    public void publishEvent(E event) {
        Map<String, Set<K>> routing = visibilityPolicy.resolve(event);
        long timestamp = timestampExtractor.apply(event);
        String tenancyId = tenancyIdExtractor != null ? tenancyIdExtractor.apply(event) : null;
        var levelEvent = new LevelEvent<>(event, timestamp, levelResolver.apply(event), tenancyId);

        for (var entry : routing.entrySet()) {
            String observerId = entry.getKey();
            ObserverState<E, K> state = observers.computeIfAbsent(observerId,
                    id -> new ObserverState<>(entry.getValue().iterator().next(), renderer));
            for (K partition : entry.getValue()) {
                state.accumulatorFor(partition).collect(levelEvent);
            }
        }
    }

    public PartitionedDrain<K> drain(String observerId, K currentPartition, long now) {
        ObserverState<E, K> state = observers.get(observerId);
        if (state == null) {
            return new PartitionedDrain<>(ObservationResult.empty(0), Map.of());
        }

        ObservationResult currentResult = state.accumulatorFor(currentPartition)
                .drainObservation(now).toCompletableFuture().join();

        var remembered = new LinkedHashMap<K, RememberedPartition>();
        for (var accEntry : state.accumulators().entrySet()) {
            K partition = accEntry.getKey();
            if (partition.equals(currentPartition)) continue;

            var accumulator = accEntry.getValue();
            var cached = state.rememberedCache().get(partition);
            if (cached != null && accumulator.eventCount() == 0) {
                remembered.put(partition, cached);
            } else {
                var result = accumulator
                        .drainObservation(now).toCompletableFuture().join();
                if (result.eventCount() > 0) {
                    var rememberedPartition = new RememberedPartition(result, now);
                    state.rememberedCache().put(partition, rememberedPartition);
                    remembered.put(partition, rememberedPartition);
                } else if (cached != null) {
                    remembered.put(partition, cached);
                }
            }
        }

        return new PartitionedDrain<>(currentResult, remembered);
    }


    public void evictPartition(String observerId, K partition) {
        ObserverState<E, K> state = observers.get(observerId);
        if (state != null) {
            state.accumulators().remove(partition);
            state.rememberedCache().remove(partition);
        }
    }

    public void clear() {
        observers.clear();
    }

    public ObserverState<E, K> observerState(String observerId) {
        return observers.get(observerId);
    }
}
