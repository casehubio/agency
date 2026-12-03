package io.casehub.agency.stigmergy.llm;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record LlmObservation(
    String patternId,
    double confidence,
    List<String> evidence,
    List<String> derivedFrom,
    Map<String, Object> details,
    String reasoning) {

    public LlmObservation {
        Objects.requireNonNull(patternId, "patternId");
        if (patternId.isBlank()) {
            throw new IllegalArgumentException("patternId must not be blank");
        }
        confidence  = Math.max(0.0, Math.min(1.0, confidence));
        evidence    = evidence != null ? List.copyOf(evidence) : List.of();
        derivedFrom = derivedFrom != null ? List.copyOf(derivedFrom) : List.of();
        details     = details != null ? Map.copyOf(details) : Map.of();
    }
}
