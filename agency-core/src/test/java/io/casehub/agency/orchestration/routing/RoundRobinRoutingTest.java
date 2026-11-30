package io.casehub.agency.orchestration.routing;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.RoutingCandidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RoundRobinRoutingTest {

    private static RoutingCandidate candidate(String name) {
        return new RoutingCandidate(
            AgentRef.external(name, null), null);
    }

    @Test
    void wrapsAroundCandidateList() {
        var routing = new RoundRobinRouting<String>();
        var candidates = List.of(candidate("a"), candidate("b"));

        assertThat(((RoutingDecision.Selected)
            routing.route(new RoutingContext<>("t", candidates, "s", 0)))
            .agents().get(0).name()).isEqualTo("a");
        assertThat(((RoutingDecision.Selected)
            routing.route(new RoutingContext<>("t", candidates, "s", 1)))
            .agents().get(0).name()).isEqualTo("b");
        assertThat(((RoutingDecision.Selected)
            routing.route(new RoutingContext<>("t", candidates, "s", 2)))
            .agents().get(0).name()).isEqualTo("a");
    }
}
