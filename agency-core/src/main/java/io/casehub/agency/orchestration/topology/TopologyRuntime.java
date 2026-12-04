package io.casehub.agency.orchestration.topology;

import io.casehub.agency.orchestration.degradation.DegradedEvent;

public interface TopologyRuntime extends AutoCloseable {

    CoordinationPlan plan();

    void onFeedback(CoordinationFeedback feedback);

    void onDegradation(DegradedEvent event);

    @Override
    default void close() {}
}
