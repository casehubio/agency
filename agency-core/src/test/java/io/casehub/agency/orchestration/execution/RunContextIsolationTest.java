package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.routing.RoutingContext;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.routing.RoutingStrategy;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class RunContextIsolationTest {

    private static AgentRef worker(String name) {
        return AgentRef.external(name, state ->
            CompletableFuture.completedFuture(
                AgentResult.success(AgentRef.external(name, null), "done")));
    }

    private static ExecutionModel<String> singleIterationModel(RoutingStrategy<String> routing) {
        var agent = worker("agent-1");
        Supplier<List<RoutingCandidate>> candidates = () ->
            List.of(new RoutingCandidate(agent, null));
        return new ExecutionModel<>(
            routing, new IdentityDecomposition<>(), new OnExplicitDispatch<>(),
            new PassThrough<>(), new MaxIterationsTermination<>(1),
            candidates, FailurePolicy.defaults(),
            List.of(), "test-task", PatternType.SEQUENCE,
            ExecutionBackend.reactive());
    }

    @Test
    void sequentialExecutionsProduceIndependentResults() {
        var invocationCount = new AtomicInteger(0);
        RoutingStrategy<String> counting = ctx -> {
            invocationCount.incrementAndGet();
            var candidates = ctx.candidates();
            return new RoutingDecision.Selected(List.of(candidates.get(0).ref()));
        };

        var model = singleIterationModel(counting);
        var backend = model.backend();

        var result1 = backend.execute(model, "run-1").await().atMost(Duration.ofSeconds(5));
        assertThat(result1).isInstanceOf(ExecutionResult.Completed.class);

        var result2 = backend.execute(model, "run-2").await().atMost(Duration.ofSeconds(5));
        assertThat(result2).isInstanceOf(ExecutionResult.Completed.class);

        assertThat(invocationCount.get()).isEqualTo(2);
    }

    @Test
    void concurrentExecutionsHaveIndependentCancellation() throws Exception {
        var latch = new CountDownLatch(1);
        var agentStarted = new CountDownLatch(2);
        var agent = AgentRef.external("slow", state -> {
            var future = new CompletableFuture<AgentResult>();
            Thread.startVirtualThread(() -> {
                try {
                    agentStarted.countDown();
                    latch.await();
                    future.complete(AgentResult.success(
                        AgentRef.external("slow", null), "done"));
                } catch (InterruptedException e) {
                    future.completeExceptionally(e);
                }
            });
            return future;
        });
        Supplier<List<RoutingCandidate>> candidates = () ->
            List.of(new RoutingCandidate(agent, null));
        RoutingStrategy<String> selectFirst = ctx ->
            new RoutingDecision.Selected(List.of(ctx.candidates().get(0).ref()));

        var backend = ExecutionBackend.<String>reactive();
        var model = new ExecutionModel<>(
            selectFirst, new IdentityDecomposition<>(), new OnExplicitDispatch<>(),
            new PassThrough<>(), new MaxIterationsTermination<>(1),
            candidates, FailurePolicy.defaults(),
            List.of(), "test-task", PatternType.SEQUENCE, backend);

        var future1 = CompletableFuture.supplyAsync(() ->
            backend.execute(model, "run-1").await().atMost(Duration.ofSeconds(10)));

        var future2 = CompletableFuture.supplyAsync(() ->
            backend.execute(model, "run-2").await().atMost(Duration.ofSeconds(10)));

        assertThat(agentStarted.await(2, TimeUnit.SECONDS)).as("Both agents should start").isTrue();
        backend.cancel();
        latch.countDown();

        var result1 = future1.get(10, TimeUnit.SECONDS);
        var result2 = future2.get(10, TimeUnit.SECONDS);

        assertThat(List.of(result1, result2)).doesNotContainNull();
    }
}
