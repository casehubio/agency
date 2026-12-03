package io.casehub.agency.stigmergy.llm;

import io.casehub.agency.orchestration.swarm.SwarmAggregationState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LlmDtoNullSafetyTest {

    @Test
    void observationDefaultsNullLists() {
        var obs = new LlmObservation("pattern-1", 0.8, null, null, null, "reasoning");
        assertThat(obs.evidence()).isEmpty();
        assertThat(obs.derivedFrom()).isEmpty();
        assertThat(obs.details()).isEmpty();
    }

    @Test
    void observationClampsHighConfidence() {
        var obs = new LlmObservation("pattern-1", 85.0, List.of(), List.of(), Map.of(), "text");
        assertThat(obs.confidence()).isEqualTo(1.0);
    }

    @Test
    void observationClampsNegativeConfidence() {
        var obs = new LlmObservation("pattern-1", -0.5, List.of(), List.of(), Map.of(), "text");
        assertThat(obs.confidence()).isEqualTo(0.0);
    }

    @Test
    void observationResponseDefaultsNullList() {
        var resp = new LlmObservationResponse(null);
        assertThat(resp.observations()).isEmpty();
    }

    @Test
    void recommendationDefaultsNullLists() {
        var rec = new LlmRecommendation("action", null, null, 0.5, "reasoning");
        assertThat(rec.parameters()).isEmpty();
        assertThat(rec.justifyingPatternIds()).isEmpty();
    }

    @Test
    void recommendationClampsHighConfidence() {
        var rec = new LlmRecommendation("action", Map.of(), List.of(), 85.0, "reasoning");
        assertThat(rec.confidence()).isEqualTo(1.0);
    }

    @Test
    void actionResponseDefaultsNullList() {
        var resp = new LlmActionResponse(null);
        assertThat(resp.actions()).isEmpty();
    }

    @Test
    void swarmAggregationStateDefaultsNullLists() {
        var state = new SwarmAggregationState(null, null, null, 0.5, null);
        assertThat(state.agreements()).isEmpty();
        assertThat(state.disagreements()).isEmpty();
        assertThat(state.complementaryObservations()).isEmpty();
        assertThat(state.minorityViewpoints()).isEmpty();
    }
}
