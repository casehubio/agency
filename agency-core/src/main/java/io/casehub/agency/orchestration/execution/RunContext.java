package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.orchestration.aggregation.AggregationResult;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

public class RunContext {

    final Map<AgentRef, Integer> activationCounts = new HashMap<>();
    final Map<AgentRef, Integer> consecutiveIdleCounts = new HashMap<>();
    @Nullable AggregationResult lastAggregationResult;
    @Nullable String lastJudgmentFeedback;
    final Instant executionStart = Instant.now();
    int iterationCount;
    volatile boolean cancelled;
    final AtomicReference<ExecutionState> currentState =
        new AtomicReference<>(new ExecutionState.Idle());
    final java.util.concurrent.LinkedBlockingQueue<DriverEvent> eventQueue = new java.util.concurrent.LinkedBlockingQueue<>();

    private final @Nullable RunContext parent;

    RunContext() {
        this(null);
    }

    RunContext(@Nullable RunContext parent) {
        this.parent = parent;
    }

    boolean isCancelled() {
        return cancelled || (parent != null && parent.isCancelled());
    }

    public void restoreState(int iterationCount,
                             java.util.Map<AgentRef, Integer> activationCounts,
                             java.util.Map<AgentRef, Integer> consecutiveIdleCounts) {
        this.iterationCount = iterationCount;
        this.activationCounts.putAll(activationCounts);
        this.consecutiveIdleCounts.putAll(consecutiveIdleCounts);
    }
}
