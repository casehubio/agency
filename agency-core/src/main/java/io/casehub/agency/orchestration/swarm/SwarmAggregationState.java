package io.casehub.agency.orchestration.swarm;

import java.util.List;

public record SwarmAggregationState(
        List<String> agreements,
        List<String> disagreements,
        List<String> complementaryObservations,
        double confidence,
        List<String> minorityViewpoints) {

    public SwarmAggregationState {
        agreements                = agreements != null ? List.copyOf(agreements) : List.of();
        disagreements             = disagreements != null ? List.copyOf(disagreements) : List.of();
        complementaryObservations = complementaryObservations != null ? List.copyOf(complementaryObservations) : List.of();
        confidence                = Math.max(0.0, Math.min(1.0, confidence));
        minorityViewpoints        = minorityViewpoints != null ? List.copyOf(minorityViewpoints) : List.of();
    }
}
