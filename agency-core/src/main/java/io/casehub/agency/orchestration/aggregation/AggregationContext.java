package io.casehub.agency.orchestration.aggregation;

public record AggregationContext<T>(T state, java.util.Optional<Object> previousState) {
    public AggregationContext(T state) {this(state, java.util.Optional.empty());}
}
