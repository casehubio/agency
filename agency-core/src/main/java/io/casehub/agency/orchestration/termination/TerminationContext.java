package io.casehub.agency.orchestration.termination;

import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.aggregation.AggregationResult;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

public record TerminationContext<T>(
        T state,
        int iterationCount,
        Duration elapsed,
        List<AgentResult> results,
        Optional<AggregationResult> aggregationResult
) {
    public TerminationContext {results = List.copyOf(results);}

    public TerminationContext(T state, int iterationCount, Duration elapsed, List<AgentResult> results) {
        this(state, iterationCount, elapsed, results, Optional.empty());
    }
}
