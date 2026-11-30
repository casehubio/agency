package io.casehub.agency.orchestration.routing;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.RoutingCandidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SequentialRoutingTest {

    private static RoutingCandidate candidate(String name) {
        return new RoutingCandidate(
            AgentRef.external(name, null), null);
    }

    @Test
    void secondExecutionStartsFromZero() {
        var routing = new SequentialRouting<String>();
        var candidates = List.of(candidate("a"), candidate("b"));

        var r0 = routing.route(new RoutingContext<>("task", candidates, "ctx", 0));
        var r1 = routing.route(new RoutingContext<>("task", candidates, "ctx", 1));
        assertThat(r0).isInstanceOf(RoutingDecision.Selected.class);
        assertThat(r1).isInstanceOf(RoutingDecision.Selected.class);

        var r2 = routing.route(new RoutingContext<>("task", candidates, "ctx", 0));
        assertThat(r2).isInstanceOf(RoutingDecision.Selected.class);

        var selected = (RoutingDecision.Selected) r2;
        assertThat(selected.agents().get(0).name()).isEqualTo("a");
    }

    @Test
    void selectsCandidateByIteration() {
        var routing = new SequentialRouting<String>();
        var candidates = List.of(candidate("a"), candidate("b"), candidate("c"));

        var r0 = routing.route(new RoutingContext<>("task", candidates, "ctx", 0));
        var r1 = routing.route(new RoutingContext<>("task", candidates, "ctx", 1));
        var r2 = routing.route(new RoutingContext<>("task", candidates, "ctx", 2));
        var r3 = routing.route(new RoutingContext<>("task", candidates, "ctx", 3));

        assertThat(((RoutingDecision.Selected) r0).agents().get(0).name()).isEqualTo("a");
        assertThat(((RoutingDecision.Selected) r1).agents().get(0).name()).isEqualTo("b");
        assertThat(((RoutingDecision.Selected) r2).agents().get(0).name()).isEqualTo("c");
        assertThat(r3).isInstanceOf(RoutingDecision.Unresolvable.class);
    }
}
