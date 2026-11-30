package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.CollectAll;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrentDispatchTest {

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void parallelPatternDispatchesConcurrently() throws Exception {
        var bothRunning = new CountDownLatch(2);
        var proceed     = new CountDownLatch(1);

        AgentRef agentA = AgentRef.external("a", state -> {
            var future = new CompletableFuture<AgentResult>();
            Thread.startVirtualThread(() -> {
                bothRunning.countDown();
                try {proceed.await(3, TimeUnit.SECONDS);} catch (InterruptedException e) {}
                future.complete(AgentResult.success(AgentRef.external("a", null), "done-a"));
            });
            return future;
        });
        AgentRef agentB = AgentRef.external("b", state -> {
            var future = new CompletableFuture<AgentResult>();
            Thread.startVirtualThread(() -> {
                bothRunning.countDown();
                try {proceed.await(3, TimeUnit.SECONDS);} catch (InterruptedException e) {}
                future.complete(AgentResult.success(AgentRef.external("b", null), "done-b"));
            });
            return future;
        });

        Supplier<List<RoutingCandidate>> candidates = () -> List.of(
                new RoutingCandidate(agentA, null),
                new RoutingCandidate(agentB, null));

        var backend = ExecutionBackend.<Object>reactive();
        var model = new ExecutionModel<>(
                ctx -> new RoutingDecision.Selected(List.of(agentA, agentB)),
                new IdentityDecomposition<>(),
                new OnExplicitDispatch<>(),
                new CollectAll<>(),
                new MaxIterationsTermination<>(1),
                candidates, FailurePolicy.defaults(),
                List.of(), "test-task", PatternType.PARALLEL, backend);

        var future = CompletableFuture.supplyAsync(() ->
                                                           backend.execute(model, "ctx").await().atMost(Duration.ofSeconds(4)));

        boolean bothStarted = bothRunning.await(2, TimeUnit.SECONDS);
        assertThat(bothStarted).as("both agents must start concurrently").isTrue();

        proceed.countDown();
        var result = future.get(3, TimeUnit.SECONDS);
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
    }
}
