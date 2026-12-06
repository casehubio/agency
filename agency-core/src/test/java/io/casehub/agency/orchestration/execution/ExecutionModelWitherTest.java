package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.CollectAll;
import io.casehub.agency.orchestration.aggregation.MajorityVote;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.routing.FirstMatchRouting;
import io.casehub.agency.orchestration.routing.RoundRobinRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionModelWitherTest {

    private ExecutionModel<Object> base() {
        return new ExecutionModel<>(
                new FirstMatchRouting<>(c -> true),
                new IdentityDecomposition<>(),
                new OnExplicitDispatch<>(),
                new PassThrough<>(),
                new MaxIterationsTermination<>(5),
                List::of,
                FailurePolicy.defaults(),
                List.of(),
                "test-task",
                PatternType.SUPERVISOR
        );
    }

    @Test
    void withRouting_replacesRouting() {
        var original = base();
        var newRouting = new RoundRobinRouting<Object>();
        var modified = original.withRouting(newRouting);

        assertThat(modified.routing()).isSameAs(newRouting);
        assertThat(modified.termination()).isSameAs(original.termination());
        assertThat(modified.task()).isEqualTo(original.task());
    }

    @Test
    void withTermination_replacesTermination() {
        var original = base();
        var newTerm = new MaxIterationsTermination<Object>(10);
        var modified = original.withTermination(newTerm);

        assertThat(modified.termination()).isSameAs(newTerm);
        assertThat(modified.routing()).isSameAs(original.routing());
    }

    @Test
    void withAggregation_replacesAggregation() {
        var original = base();
        var newAgg = new MajorityVote<Object>();
        var modified = original.withAggregation(newAgg);

        assertThat(modified.aggregation()).isSameAs(newAgg);
    }

    @Test
    void withListeners_replacesListeners() {
        var original = base();
        ExecutionEventListener listener = new ExecutionEventListener() {};
        var modified = original.withListeners(List.of(listener));

        assertThat(modified.listeners()).containsExactly(listener);
        assertThat(original.listeners()).isEmpty();
    }

    @Test
    void withFailurePolicy_replacesPolicy() {
        var original = base();
        var newPolicy = new FailurePolicy(
                FailurePolicy.RoutingFailureAction.ESCALATE,
                FailurePolicy.AggregationFailureAction.ESCALATE,
                new FailurePolicy.AgentRetryPolicy(5, java.time.Duration.ofSeconds(2),
                        FailurePolicy.BackoffStrategy.EXPONENTIAL,
                        FailurePolicy.AgentFailureAction.ESCALATE));
        var modified = original.withFailurePolicy(newPolicy);

        assertThat(modified.failurePolicy()).isSameAs(newPolicy);
    }

    @Test
    void modelCustomizer_appliesTransformation() {
        var original = base();
        ModelCustomizer<Object> customizer = m -> m.withRouting(new RoundRobinRouting<>());
        var modified = customizer.customize(original);

        assertThat(modified.routing()).isInstanceOf(RoundRobinRouting.class);
    }
}
