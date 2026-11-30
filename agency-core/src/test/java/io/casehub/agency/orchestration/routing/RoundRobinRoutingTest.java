package io.casehub.agency.orchestration.routing;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.worker.api.Worker;
import io.casehub.worker.api.WorkerResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RoundRobinRoutingTest {

    @Test
    void cyclesThroughCandidates() {
        var worker1 = Worker.builder()
                            .name("w1")
                            .capabilityNames("test")
                            .function(x -> WorkerResult.of(Map.of()))
                            .build();
        var worker2 = Worker.builder()
                            .name("w2")
                            .capabilityNames("test")
                            .function(x -> WorkerResult.of(Map.of()))
                            .build();
        var agent1 = new AgentRef.WorkerAgent(worker1);
        var agent2 = new AgentRef.WorkerAgent(worker2);
        var candidates = List.of(
                new RoutingCandidate(agent1, null),
                new RoutingCandidate(agent2, null));

        var routing = new RoundRobinRouting<Object>();

        var first  = (RoutingDecision.Selected) routing.route(new RoutingContext<>("task", candidates, null, 0));
        var second = (RoutingDecision.Selected) routing.route(new RoutingContext<>("task", candidates, null, 1));
        var third  = (RoutingDecision.Selected) routing.route(new RoutingContext<>("task", candidates, null, 2));

        assertThat(first.agents()).containsExactly(agent1);
        assertThat(second.agents()).containsExactly(agent2);
        assertThat(third.agents()).containsExactly(agent1);
    }

    @Test
    void returnsUnresolvableForEmptyCandidates() {
        var routing = new RoundRobinRouting<Object>();
        var ctx = new RoutingContext<>("task", List.of(), null);

        var decision = routing.route(ctx);
        assertThat(decision).isInstanceOf(RoutingDecision.Unresolvable.class);
    }
}
