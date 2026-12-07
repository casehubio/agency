package io.casehub.agency.governance.routing.agent;

import io.casehub.api.spi.routing.RoutingOutcome;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultCbrOutcomeWeightsTest {

    @Test
    void cancelledOutcomeHasDistinctWeight() {
        var weights = new DefaultCbrOutcomeWeights().weights();
        assertThat(weights.get(RoutingOutcome.CANCELLED)).isEqualTo(0.25);
    }

    @Test
    void cancelledIsNotSameAsFailure() {
        var weights = new DefaultCbrOutcomeWeights().weights();
        assertThat(weights.get(RoutingOutcome.CANCELLED))
                .isNotEqualTo(weights.get(RoutingOutcome.FAILURE));
    }

    @Test
    void allExpectedOutcomesPresent() {
        var weights = new DefaultCbrOutcomeWeights().weights();
        assertThat(weights).containsKeys(
                RoutingOutcome.SUCCESS,
                RoutingOutcome.GATE_EXPIRED,
                RoutingOutcome.GATE_REJECTED,
                RoutingOutcome.CANCELLED,
                RoutingOutcome.FAILURE);
    }
}
