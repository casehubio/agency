package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.routing.FirstMatchRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class ChoreographedDriverTest {

    private ExecutionModel<String> model(int maxIterations) {
        return model(maxIterations, AgentRef.external((Object input) ->
                                                              CompletableFuture.completedFuture(AgentResult.success(null, "done"))));
    }

    private ExecutionModel<String> model(int maxIterations, AgentRef agent) {
        return new ExecutionModel<>(
                new FirstMatchRouting<>(c -> true),
                new IdentityDecomposition<>(),
                new OnExplicitDispatch<>(),
                new PassThrough<>(),
                new MaxIterationsTermination<>(maxIterations),
                () -> List.of(new RoutingCandidate(agent, null)),
                FailurePolicy.defaults(),
                List.of(), "test");
    }

    @Test
    void noEventSourceBlocksUntilSignalled() {
        var callCount = new AtomicInteger(0);
        var agent = AgentRef.external((Object input) -> {
            callCount.incrementAndGet();
            return CompletableFuture.completedFuture(AgentResult.success(null, "reactive"));
        });

        var driver = new ChoreographedDriver<String>();
        var future = CompletableFuture.supplyAsync(() ->
                                                           driver.execute(model(3, agent), "state").await().atMost(Duration.ofSeconds(5)));

        await().atMost(1, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(callCount.get()).as("should block before first signal").isLessThanOrEqualTo(0));

        driver.signal("wake-1");
        await().atMost(1, TimeUnit.SECONDS).until(() -> callCount.get() >= 1);
        driver.signal("wake-2");
        await().atMost(1, TimeUnit.SECONDS).until(() -> callCount.get() >= 2);
        driver.signal("wake-3");

        var result = future.join();
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        assertThat(callCount.get()).isEqualTo(3);
    }

    @Test
    void eventDrivenModeWaitsForEvents() {
        var callCount = new AtomicInteger(0);
        var agent = AgentRef.external((Object input) -> {
            callCount.incrementAndGet();
            return CompletableFuture.completedFuture(AgentResult.success(null, "done"));
        });

        var driver = new ChoreographedDriver<>(
                AgentInvoker.<String>defaultInvoker(),
                EventConcurrencyPolicy.serialize(),
                sink -> {
                    new Thread(() -> {
                        try {new CountDownLatch(1).await(10, TimeUnit.MILLISECONDS);} catch (InterruptedException ignored) {}
                        sink.accept(DriverEvent.signal("trigger-1"));
                        try {new CountDownLatch(1).await(10, TimeUnit.MILLISECONDS);} catch (InterruptedException ignored) {}
                        sink.accept(DriverEvent.signal("trigger-2"));
                    }).start();
                    return EventSource.Cancellation.of(() -> {});
                });

        var result = driver.execute(model(2, agent), "state").await().indefinitely();

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        assertThat(callCount.get()).isEqualTo(2);
    }

    @Test
    void signalWakesDriverDirectly() {
        var callCount = new AtomicInteger(0);
        var agent = AgentRef.external((Object input) -> {
            callCount.incrementAndGet();
            return CompletableFuture.completedFuture(AgentResult.success(null, "done"));
        });

        var driver = new ChoreographedDriver<>(
                AgentInvoker.<String>defaultInvoker(),
                EventConcurrencyPolicy.serialize());

        var future = CompletableFuture.supplyAsync(() ->
                                                           driver.execute(model(1, agent), "state").await().indefinitely());

        await().atMost(1, TimeUnit.SECONDS).until(() -> !future.isDone());
        driver.signal("manual");

        var result = future.join();
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        assertThat(callCount.get()).isEqualTo(1);
    }

    @Test
    void cancelDuringEventWaitExitsCleanly() {
        var driver = new ChoreographedDriver<>(
                AgentInvoker.<String>defaultInvoker(),
                EventConcurrencyPolicy.serialize(),
                sink -> EventSource.Cancellation.of(() -> {}));

        var future = CompletableFuture.supplyAsync(() ->
                                                           driver.execute(model(100), "state").await().indefinitely());

        await().atMost(1, TimeUnit.SECONDS).until(() -> !future.isDone());
        driver.cancel();

        var result = future.join();
        assertThat(result).isInstanceOf(ExecutionResult.Cancelled.class);
    }

    @Test
    void eventSourceCancelledOnDriverCompletion() {
        var sourceCancel = new AtomicBoolean(false);
        var agent = AgentRef.external((Object input) ->
                                              CompletableFuture.completedFuture(AgentResult.success(null, "done")));

        var driver = new ChoreographedDriver<>(
                AgentInvoker.<String>defaultInvoker(),
                EventConcurrencyPolicy.serialize(),
                sink -> {
                    sink.accept(DriverEvent.signal("go"));
                    return EventSource.Cancellation.of(() -> sourceCancel.set(true));
                });

        driver.execute(model(1, agent), "state").await().indefinitely();
        assertThat(sourceCancel.get()).isTrue();
    }

    @Test
    void cancelDuringAgentDispatchExitsAfterIteration() {
        var dispatchStarted = new AtomicBoolean(false);
        var agent = AgentRef.external((Object input) -> {
            dispatchStarted.set(true);
            var future = new CompletableFuture<AgentResult>();
            new Thread(() -> {
                try {new CountDownLatch(1).await(50, TimeUnit.MILLISECONDS);} catch (InterruptedException ignored) {}
                future.complete(AgentResult.success(null, "done"));
            }).start();
            return future;
        });

        var driver = new ChoreographedDriver<>(
                AgentInvoker.<String>defaultInvoker(),
                EventConcurrencyPolicy.serialize(),
                sink -> {
                    sink.accept(DriverEvent.signal("go"));
                    return EventSource.Cancellation.of(() -> {});
                });

        var future = CompletableFuture.supplyAsync(() ->
                                                           driver.execute(model(100, agent), "state").await().indefinitely());

        await().atMost(Duration.ofSeconds(2)).untilTrue(dispatchStarted);
        driver.cancel();

        var result = future.join();
        assertThat(result).isInstanceOf(ExecutionResult.Cancelled.class);
    }

    @Test
    void tickerDrivesPeriodicIterations() {
        var iterationCount = new AtomicInteger(0);
        var agent = AgentRef.external((Object input) -> {
            iterationCount.incrementAndGet();
            return CompletableFuture.completedFuture(AgentResult.success(null, "done"));
        });

        var executor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        try {
            var driver = new ChoreographedDriver<>(
                    AgentInvoker.<String>defaultInvoker(),
                    EventConcurrencyPolicy.serialize(),
                    EventSource.ticker(Duration.ofMillis(50), executor));

            var result = driver.execute(model(3, agent), "state").await().indefinitely();

            assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
            assertThat(iterationCount.get()).isEqualTo(3);
        } finally {
            executor.shutdownNow();
        }
    }
}
