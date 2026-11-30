package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.routing.FirstMatchRouting;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

class AgentInvokerTest {

    @Test
    void defaultInvokerDispatchesExternalAgent() {
        var agent = AgentRef.external((Object input) ->
                                              CompletableFuture.completedFuture(AgentResult.success(null, "output")));

        var invoker = AgentInvoker.defaultInvoker();
        var result  = invoker.invoke(agent, "state").await().indefinitely();

        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.SUCCESS);
        assertThat(result.output()).isEqualTo("output");
    }

    @Test
    void defaultInvokerReturnsFailureForUnsupportedVariant() {
        var agent = AgentRef.worker(
                io.casehub.worker.api.Worker.builder()
                                            .name("test").capabilityName("cap").noFunction().build());

        var invoker = AgentInvoker.defaultInvoker();
        var result  = invoker.invoke(agent, "state").await().indefinitely();

        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.UNSUPPORTED);
    }

    @Test
    void defaultInvokerDispatchesComposedAgent() {
        var innerAgent = AgentRef.external((Object input) ->
                                                   CompletableFuture.completedFuture(AgentResult.success(null, "inner-output")));

        var innerModel = new ExecutionModel<>(
                new FirstMatchRouting<>(c -> true),
                new io.casehub.agency.orchestration.decomposition.IdentityDecomposition<>(),
                new io.casehub.agency.orchestration.activation.OnExplicitDispatch<>(),
                new io.casehub.agency.orchestration.aggregation.PassThrough<>(),
                new io.casehub.agency.orchestration.termination.MaxIterationsTermination<>(1),
                () -> List.of(new io.casehub.agency.core.RoutingCandidate(innerAgent, null)),
                io.casehub.agency.core.FailurePolicy.defaults(),
                List.of(),
                "inner-task"
        );
        var composed = AgentRef.composed(innerModel);

        var invoker = AgentInvoker.defaultInvoker();
        var result  = invoker.invoke(composed, "state").await().indefinitely();

        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.SUCCESS);
    }

    @Test
    void defaultInvokerReturnsFailureForChannelAgent() {
        var agent   = AgentRef.channel(java.util.UUID.randomUUID(), null);
        var invoker = AgentInvoker.defaultInvoker();
        var result  = invoker.invoke(agent, "state").await().indefinitely();

        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.UNSUPPORTED);
        assertThat(result.output().toString()).contains("ChannelAgent");
    }

    @Test
    void defaultInvokerReturnsFailureForHumanAgent() {
        var agent   = AgentRef.human(null);
        var invoker = AgentInvoker.defaultInvoker();
        var result  = invoker.invoke(agent, "state").await().indefinitely();

        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.UNSUPPORTED);
        assertThat(result.output().toString()).contains("HumanAgent");
    }

    @Test
    void withFallbackDelegatesToFallbackOnUnsupported() {
        var workerAgent = AgentRef.worker(
                io.casehub.worker.api.Worker.builder()
                                            .name("test").capabilityName("cap").noFunction().build());

        AgentInvoker<Object> custom = (agent, state) ->
                                              io.smallrye.mutiny.Uni.createFrom().item(AgentResult.success(agent, "custom-handled"));

        var invoker = AgentInvoker.<Object>defaultInvoker().withFallback(custom);
        var result  = invoker.invoke(workerAgent, "state").await().indefinitely();

        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.SUCCESS);
        assertThat(result.output()).isEqualTo("custom-handled");
    }

    @Test
    void withFallbackDoesNotDelegateOnSuccess() {
        var agent = AgentRef.external((Object input) ->
                                              CompletableFuture.completedFuture(AgentResult.success(null, "primary")));

        AgentInvoker<Object> fallback = (a, s) ->
                                                io.smallrye.mutiny.Uni.createFrom().item(AgentResult.success(a, "fallback"));

        var invoker = AgentInvoker.<Object>defaultInvoker().withFallback(fallback);
        var result  = invoker.invoke(agent, "state").await().indefinitely();

        assertThat(result.output()).isEqualTo("primary");
    }

    @Test
    void composedAgentUsesBackendWhenPresent() {
        var backendResult = new ExecutionResult.Completed("from-backend");
        ExecutionBackend<Object> backend = (m, ctx) ->
                                                   io.smallrye.mutiny.Uni.createFrom().item(backendResult);
        var innerModel = new ExecutionModel<>(
                new FirstMatchRouting<>(c -> true),
                new io.casehub.agency.orchestration.decomposition.IdentityDecomposition<>(),
                new io.casehub.agency.orchestration.activation.OnExplicitDispatch<>(),
                new io.casehub.agency.orchestration.aggregation.PassThrough<>(),
                new io.casehub.agency.orchestration.termination.MaxIterationsTermination<>(1),
                List::of,
                io.casehub.agency.core.FailurePolicy.defaults(),
                List.of(), "test", null, backend);
        var                  composed = AgentRef.composed(innerModel);
        AgentInvoker<String> invoker  = AgentInvoker.defaultInvoker();
        var                  result   = invoker.invoke(composed, "input").await().indefinitely();
        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.SUCCESS);
        assertThat(result.output()).isEqualTo("from-backend");
    }


}
