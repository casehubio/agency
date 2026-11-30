package io.casehub.agency.orchestration.aggregation;

public sealed interface AggregationResult
        permits AggregationResult.Resolved, AggregationResult.Partial,
                AggregationResult.Deadlocked {

    record Resolved(Object value) implements AggregationResult {}
    record Partial(Object collected, int remaining, Object nextState) implements AggregationResult {
        public Partial(Object collected, int remaining) { this(collected, remaining, collected); }
    }
    record Deadlocked(String reason) implements AggregationResult {}
}
