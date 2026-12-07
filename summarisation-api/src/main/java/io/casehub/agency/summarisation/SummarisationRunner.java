package io.casehub.agency.summarisation;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

public class SummarisationRunner<IN, OUT> implements Tickable {

    private static final System.Logger LOG               = System.getLogger(SummarisationRunner.class.getName());
    private static final String        DEFAULT_PARTITION = "__default__";

    private final EventAccumulator<IN>                   accumulator;
    private final Compactor<IN>                          compactor;
    private final Summariser<IN, OUT>                    summariser;
    private final EventStreamBus<OUT>                    outputBus;
    private final EventLevel                             outputLevel;
    private final Consumer<List<LevelEvent<IN>>>         onFailure;
    private final ConcurrentHashMap<String, Object>      partitionState = new ConcurrentHashMap<>();
    private final EmissionPolicy<IN, ?>                  emissionPolicy;
    private final StateStore<?>                          stateStore;
    private final Function<List<LevelEvent<IN>>, String> stateKeyResolver;
    private final OutputProcessor<OUT, ?>                outputProcessor;

    public SummarisationRunner(WindowPolicy policy,
                               Summariser<IN, OUT> summariser,
                               EventStreamBus<OUT> outputBus,
                               EventLevel outputLevel) {
        this(policy, null, summariser, outputBus, outputLevel, null);
    }

    public SummarisationRunner(WindowPolicy policy,
                               Compactor<IN> compactor,
                               Summariser<IN, OUT> summariser,
                               EventStreamBus<OUT> outputBus,
                               EventLevel outputLevel) {
        this(policy, compactor, summariser, outputBus, outputLevel, null);
    }

    public SummarisationRunner(WindowPolicy policy,
                               Summariser<IN, OUT> summariser,
                               EventStreamBus<OUT> outputBus,
                               EventLevel outputLevel,
                               Consumer<List<LevelEvent<IN>>> onFailure) {
        this(policy, null, summariser, outputBus, outputLevel, onFailure);
    }

    public SummarisationRunner(WindowPolicy policy,
                               Compactor<IN> compactor,
                               Summariser<IN, OUT> summariser,
                               EventStreamBus<OUT> outputBus,
                               EventLevel outputLevel,
                               Consumer<List<LevelEvent<IN>>> onFailure) {
        this.accumulator      = new EventAccumulator<>(policy);
        this.compactor        = compactor;
        this.summariser       = summariser;
        this.outputBus        = outputBus;
        this.outputLevel      = outputLevel;
        this.onFailure        = onFailure;
        this.emissionPolicy   = null;
        this.stateStore       = null;
        this.stateKeyResolver = null;
        this.outputProcessor  = null;
    }

    SummarisationRunner(Builder<IN, OUT> b) {
        this.accumulator      = new EventAccumulator<>(WindowPolicy.ofCount(Integer.MAX_VALUE));
        this.compactor        = b.compactor;
        this.summariser       = b.summariser;
        this.outputBus        = b.outputBus;
        this.outputLevel      = b.outputLevel;
        this.onFailure        = b.onFailure;
        this.emissionPolicy   = b.emissionPolicy != null
                                ? b.emissionPolicy
                                : new WindowPolicyEmission<>(b.windowPolicy);
        this.stateStore       = b.stateStore;
        this.stateKeyResolver = b.stateKeyResolver;
        this.outputProcessor  = b.outputProcessor;
    }

    public static <IN, OUT> Builder<IN, OUT> builder(
            Summariser<IN, OUT> summariser,
            EventStreamBus<OUT> outputBus,
            EventLevel outputLevel) {
        return new Builder<>(summariser, outputBus, outputLevel);
    }

    public void collect(LevelEvent<IN> event) {
        accumulator.collect(event);
    }

    public synchronized CompletionStage<Void> tick(long now) {
        if (emissionPolicy != null) {
            return tickWithPolicy(now);
        }
        return tickLegacy(now);
    }

    private CompletionStage<Void> tickLegacy(long now) {
        var batch = accumulator.drainIfReady(now);
        if (batch.isEmpty()) {return CompletableFuture.completedFuture(null);}
        process(batch, now, "Summarisation");
        return CompletableFuture.completedFuture(null);
    }

    @SuppressWarnings("unchecked")
    private CompletionStage<Void> tickWithPolicy(long now) {
        var buffered = accumulator.peekBuffer();
        if (buffered.isEmpty()) {return CompletableFuture.completedFuture(null);}
        String partitionKey = resolvePartitionKey(buffered);
        Object state        = resolveState(partitionKey);
        var    typedPolicy  = (EmissionPolicy<IN, Object>) emissionPolicy;
        if (!typedPolicy.shouldEmit(buffered, state, now)) {
            return CompletableFuture.completedFuture(null);
        }
        var batch = accumulator.drain();
        process(batch, now, "Summarisation");
        return CompletableFuture.completedFuture(null);
    }

    public synchronized CompletionStage<Void> flush() {
        var batch = accumulator.drain();
        if (batch.isEmpty()) {return CompletableFuture.completedFuture(null);}
        process(batch, System.currentTimeMillis(), "Flush");
        return CompletableFuture.completedFuture(null);
    }

    private void process(List<LevelEvent<IN>> drained, long now, String what) {
        var byTenant = splitByTenancy(drained);
        for (var batch : byTenant) {
            processOneTenant(batch, now, what);
        }
    }

    /**
     * The accumulator is shared by every tenant on the input bus, so one drained batch can mix
     * tenants. State, compaction and published tenancy are all per tenant, so the batch is
     * split before any of them is applied. Arrival order is kept within and between tenants.
     */
    private List<List<LevelEvent<IN>>> splitByTenancy(List<LevelEvent<IN>> drained) {
        var byTenant = new java.util.LinkedHashMap<java.util.Optional<String>, List<LevelEvent<IN>>>();
        for (var event : drained) {
            byTenant.computeIfAbsent(java.util.Optional.ofNullable(event.tenancyId()),
                                     k -> new java.util.ArrayList<>()).add(event);
        }
        return List.copyOf(byTenant.values());
    }

    private void processOneTenant(List<LevelEvent<IN>> drained, long now, String what) {
        List<LevelEvent<IN>> batch = drained;
        try {
            if (compactor != null) {
                batch = compactor.compact(drained);
            }
            completeSummarisation(batch, now);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    what + " failed, batch size=" + batch.size(), e);
            if (onFailure != null) {
                onFailure.accept(batch);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void completeSummarisation(List<LevelEvent<IN>> batch, long now) {
        String tenancyId    = batch.isEmpty() ? null : batch.get(0).tenancyId();
        String partitionKey = resolvePartitionKey(batch);
        if (summariser instanceof StatefulSummariser<IN, OUT, ?> stateful) {
            var    typedStateful = (StatefulSummariser<IN, OUT, Object>) stateful;
            Object prevState     = resolveState(partitionKey);
            var    result        = typedStateful.summarise(batch, prevState).toCompletableFuture().join();
            if (result.newState() != null) {
                partitionState.put(partitionKey, result.newState());
                if (stateStore != null) {
                    ((StateStore<Object>) stateStore).store(partitionKey, result.newState());
                }
            }
            publishOutputs(result.outputs(), result.newState(), tenancyId, now);
        } else {
            var results = summariser.summarise(batch).toCompletableFuture().join();
            publishOutputs(results, null, tenancyId, now);
        }
    }

    @SuppressWarnings("unchecked")
    private void publishOutputs(List<OUT> outputs, Object state, String tenancyId, long now) {
        if (outputProcessor != null) {
            outputs = ((OutputProcessor<OUT, Object>) outputProcessor).process(outputs, state);
        }
        for (var payload : outputs) {
            outputBus.publish(new LevelEvent<>(payload, now, outputLevel, tenancyId));
        }
    }


    @SuppressWarnings("unchecked")
    private Object resolveState(String partitionKey) {
        Object state = partitionState.get(partitionKey);
        if (state == null && stateStore != null) {
            state = ((StateStore<Object>) stateStore).load(partitionKey);
            if (state != null) {
                partitionState.put(partitionKey, state);
            }
        }
        return state;
    }

    private String resolvePartitionKey(List<LevelEvent<IN>> batch) {
        if (stateKeyResolver != null && !batch.isEmpty()) {
            return stateKeyResolver.apply(batch);
        }
        if (batch.isEmpty()) {return DEFAULT_PARTITION;}
        String tenancyId = batch.get(0).tenancyId();
        return tenancyId != null ? tenancyId : DEFAULT_PARTITION;
    }

    public void clear() {
        accumulator.clear();
        partitionState.clear();
    }

    @SuppressWarnings("unchecked")
    public void evictState(String partitionKey) {
        partitionState.remove(partitionKey);
        if (stateStore != null) {
            ((StateStore<Object>) stateStore).delete(partitionKey);
        }
    }


    public int size() {
        return accumulator.size();
    }

    public static class Builder<IN, OUT> {
        final Summariser<IN, OUT> summariser;
        final EventStreamBus<OUT> outputBus;
        final EventLevel          outputLevel;
        WindowPolicy                           windowPolicy;
        EmissionPolicy<IN, ?>                  emissionPolicy;
        StateStore<?>                          stateStore;
        Function<List<LevelEvent<IN>>, String> stateKeyResolver;
        OutputProcessor<OUT, ?>                outputProcessor;
        Compactor<IN>                          compactor;
        Consumer<List<LevelEvent<IN>>>         onFailure;

        Builder(Summariser<IN, OUT> summariser,
                EventStreamBus<OUT> outputBus,
                EventLevel outputLevel) {
            this.summariser  = summariser;
            this.outputBus   = outputBus;
            this.outputLevel = outputLevel;
        }

        public Builder<IN, OUT> windowPolicy(WindowPolicy policy) {
            this.windowPolicy = policy;
            return this;
        }

        public <S> Builder<IN, OUT> emissionPolicy(EmissionPolicy<IN, S> policy) {
            this.emissionPolicy = policy;
            return this;
        }

        public <S> Builder<IN, OUT> stateStore(StateStore<S> store) {
            this.stateStore = store;
            return this;
        }

        public Builder<IN, OUT> stateKeyResolver(
                Function<List<LevelEvent<IN>>, String> resolver) {
            this.stateKeyResolver = resolver;
            return this;
        }

        public <S> Builder<IN, OUT> outputProcessor(OutputProcessor<OUT, S> processor) {
            this.outputProcessor = processor;
            return this;
        }

        public Builder<IN, OUT> compactor(Compactor<IN> compactor) {
            this.compactor = compactor;
            return this;
        }

        public Builder<IN, OUT> onFailure(Consumer<List<LevelEvent<IN>>> onFailure) {
            this.onFailure = onFailure;
            return this;
        }

        public SummarisationRunner<IN, OUT> build() {
            if (windowPolicy == null && emissionPolicy == null) {
                throw new IllegalStateException(
                        "Either windowPolicy or emissionPolicy must be set");
            }
            if (windowPolicy != null && emissionPolicy != null) {
                throw new IllegalStateException(
                        "Cannot set both windowPolicy and emissionPolicy");
            }
            return new SummarisationRunner<>(this);
        }
    }
}
