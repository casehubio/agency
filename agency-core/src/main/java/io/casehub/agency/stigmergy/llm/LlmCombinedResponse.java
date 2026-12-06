package io.casehub.agency.stigmergy.llm;

import java.util.List;

public record LlmCombinedResponse(
    List<LlmObservation> observations,
    List<LlmRecommendation> actions) {

    public LlmCombinedResponse {
        observations = observations != null ? List.copyOf(observations) : List.of();
        actions = actions != null ? List.copyOf(actions) : List.of();
    }
}
