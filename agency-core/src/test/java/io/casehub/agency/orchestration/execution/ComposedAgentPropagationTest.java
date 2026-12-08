package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.routing.SequentialRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class ComposedAgentPropagationTest {

    @Test
    void nestedComposedAgentUsesOuterInvoker() {
        var customInvokerUsed = new AtomicBoolean(false);

        var innerAgent = AgentRef.external("inner", state ->
            CompletableFuture.completedFuture(
                AgentResult.success(AgentRef.external("inner", null), "inner-done")));

        var innerModel = buildModel(innerAgent);
        var composedAgent = AgentRef.composed(innerModel);

        var outerModel = buildModel(composedAgent);

        AgentInvoker<String> customInvoker = (agent, state) -> {
            if (agent instanceof AgentRef.ExternalAgent) {
                customInvokerUsed.set(true);
            }
            return AgentInvoker.<String>defaultInvoker().invoke(agent, state);
        };

        var driver = new OrchestratedDriver<>(customInvoker);
        var result = driver.execute(outerModel, "test").await().atMost(Duration.ofSeconds(5));

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        assertThat(customInvokerUsed.get())
            .as("outer invoker should be propagated to nested ComposedAgent execution")
            .isTrue();
    }

    @Test
    void cancellingOuterRunCancelsNestedComposedAgent() throws Exception {
        var nestedIterations = new java.util.concurrent.atomic.AtomicInteger(0);

        var countingAgent = AgentRef.external("counting", state -> {
            nestedIterations.incrementAndGet();
            try { new CountDownLatch(1).await(5, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return CompletableFuture.completedFuture(
                AgentResult.success(AgentRef.external("counting", null), "done"));
        });

        var innerModel = buildLoopModel(countingAgent, 10_000);
        var composedAgent = AgentRef.composed(innerModel);

        var outerModel = buildLoopModel(composedAgent, 1);
        var driver = new OrchestratedDriver<String>();

        var future = CompletableFuture.supplyAsync(() ->
            driver.execute(outerModel, "test").await().atMost(Duration.ofSeconds(10)));

        await().atMost(2, TimeUnit.SECONDS).until(() -> nestedIterations.get() > 0);
        driver.cancel();

        var result = future.get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(nestedIterations.get())
            .as("nested execution should stop early due to parent cancel propagation")
            .isGreaterThan(0)
            .isLessThan(10_000);
    }

    private static ExecutionModel<String> buildModel(AgentRef agent) {
        return buildLoopModel(agent, 1);
    }

    private static ExecutionModel<String> buildLoopModel(AgentRef agent, int maxIterations) {
        Supplier<List<RoutingCandidate>> candidates = () ->
            List.of(new RoutingCandidate(agent, null));
        return new ExecutionModel<>(
            ctx -> new RoutingDecision.Selected(List.of(ctx.candidates().get(0).ref())),
            new IdentityDecomposition<>(), new OnExplicitDispatch<>(),
            new PassThrough<>(), new MaxIterationsTermination<>(maxIterations),
            candidates, FailurePolicy.defaults(),
            List.of(), "test-task", PatternType.LOOP, null, null);
    }
}
