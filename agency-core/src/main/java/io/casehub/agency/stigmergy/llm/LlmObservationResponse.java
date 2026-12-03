package io.casehub.agency.stigmergy.llm;

import java.util.List;

public record LlmObservationResponse(List<LlmObservation> observations) {

    public LlmObservationResponse {
        observations = observations != null ? List.copyOf(observations) : List.of();
    }
}
