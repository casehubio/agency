package io.casehub.agency.orchestration.pattern;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.execution.ExecutionResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static io.casehub.agency.orchestration.pattern.Patterns.conditional;
import static org.assertj.core.api.Assertions.assertThat;

class ConditionalBuilderTest {

    @Test
    void routesBasedOnPredicate() {
        var agent = AgentRef.external((Object i) ->
                CompletableFuture.completedFuture(AgentResult.success(null, "routed")));

        var result = conditional()
                .when(c -> true, agent)
                .execute("state").await().indefinitely();

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
    }

    @Test
    void multipleBranchesSecondMatches() {
        var agentA = AgentRef.external((Object i) ->
                                               CompletableFuture.completedFuture(AgentResult.success(null, "A")));
        var agentB = AgentRef.external((Object i) ->
                                               CompletableFuture.completedFuture(AgentResult.success(null, "B")));

        var result = Patterns.<String>conditional()
                             .when(s -> s.equals("route-A"), agentA)
                             .when(s -> s.equals("route-B"), agentB)
                             .execute("route-B").await().indefinitely();

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        @SuppressWarnings("unchecked")
        var results = (List<AgentResult>) ((ExecutionResult.Completed) result).result();
        assertThat(results).hasSize(1);
        assertThat(results.get(0).output()).isEqualTo("B");
    }

    @Test
    void otherwiseBranchUsedWhenNoMatch() {
        var agentA = AgentRef.external((Object i) ->
                                               CompletableFuture.completedFuture(AgentResult.success(null, "A")));
        var fallback = AgentRef.external((Object i) ->
                                                 CompletableFuture.completedFuture(AgentResult.success(null, "fallback")));

        var result = Patterns.<String>conditional()
                             .when(s -> s.equals("route-A"), agentA)
                             .otherwise(fallback)
                             .execute("unknown").await().indefinitely();

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        @SuppressWarnings("unchecked")
        var results = (List<AgentResult>) ((ExecutionResult.Completed) result).result();
        assertThat(results).hasSize(1);
        assertThat(results.get(0).output()).isEqualTo("fallback");
    }


}
