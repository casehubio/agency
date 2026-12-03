package io.casehub.agency.stigmergy.llm;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record LlmRecommendation(
    String actionType,
    Map<String, Object> parameters,
    List<String> justifyingPatternIds,
    double confidence,
    String reasoning) {

    public LlmRecommendation {
        Objects.requireNonNull(actionType, "actionType");
        confidence           = Math.max(0.0, Math.min(1.0, confidence));
        parameters           = parameters != null ? Map.copyOf(parameters) : Map.of();
        justifyingPatternIds = justifyingPatternIds != null ? List.copyOf(justifyingPatternIds) : List.of();
    }
}
