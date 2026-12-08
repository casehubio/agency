package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.ActivationContext;
import io.casehub.agency.orchestration.activation.ActivationRule;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.AggregationResult;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.routing.FirstMatchRouting;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class AbstractExecutionDriverTest {

    @Nested
    class ActivationContextPopulation {

        @Test
        void populatesActivationCountAcrossIterations() {
            var capturedContexts = new ArrayList<ActivationContext<String>>();
            ActivationRule<String> capturingActivation = ctx -> {
                capturedContexts.add(ctx);
                return true;
            };

            var agent = AgentRef.external((Object input) ->
                    CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
            var candidate = new RoutingCandidate(agent, null);

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    capturingActivation,
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(3),
                    () -> List.of(candidate),
                    FailurePolicy.defaults(),
                    List.of(), "test");

            var driver = new OrchestratedDriver<String>();
            driver.execute(model, "ctx").await().indefinitely();

            assertThat(capturedContexts).hasSize(3);
            assertThat(capturedContexts.get(0).activationCount()).isEqualTo(0);
            assertThat(capturedContexts.get(1).activationCount()).isEqualTo(1);
            assertThat(capturedContexts.get(2).activationCount()).isEqualTo(2);
        }

        @Test
        void lastAggregationResultCarriesForwardFromPreviousIteration() {
            var capturedContexts = new ArrayList<ActivationContext<String>>();
            ActivationRule<String> capturingActivation = ctx -> {
                capturedContexts.add(ctx);
                return true;
            };

            var agent = AgentRef.external((Object input) ->
                    CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
            var candidate = new RoutingCandidate(agent, null);

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    capturingActivation,
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(3),
                    () -> List.of(candidate),
                    FailurePolicy.defaults(),
                    List.of(), "test");

            var driver = new OrchestratedDriver<String>();
            driver.execute(model, "ctx").await().indefinitely();

            assertThat(capturedContexts).hasSize(3);
            assertThat(capturedContexts.get(0).lastAggregationResult()).isEmpty();
            assertThat(capturedContexts.get(1).lastAggregationResult()).isPresent();
            assertThat(capturedContexts.get(1).lastAggregationResult().get())
                    .isInstanceOf(AggregationResult.class);
            assertThat(capturedContexts.get(2).lastAggregationResult()).isPresent();
        }

        @Test
        void consecutiveIdleActivationsIncrementsOnSkipAndResetsOnActivation() {
            var capturedContexts = new ArrayList<ActivationContext<String>>();
            var callCount = new int[]{0};
            ActivationRule<String> alternatingActivation = ctx -> {
                capturedContexts.add(ctx);
                boolean activate = callCount[0] != 1;
                callCount[0]++;
                return activate;
            };

            var agent = AgentRef.external((Object input) ->
                    CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
            var candidate = new RoutingCandidate(agent, null);

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    alternatingActivation,
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(3),
                    () -> List.of(candidate),
                    FailurePolicy.defaults(),
                    List.of(), "test");

            var driver = new OrchestratedDriver<String>();
            driver.execute(model, "ctx").await().indefinitely();

            assertThat(capturedContexts.get(0).consecutiveIdleActivations()).isEqualTo(0);
            assertThat(capturedContexts.get(1).consecutiveIdleActivations()).isEqualTo(0);
            assertThat(capturedContexts.get(2).consecutiveIdleActivations()).isEqualTo(1);
        }
    }

    @Nested
    class ExecutionLifecycle {

        @Test
        void callsOnExecutionStartBeforeLoopAndOnExecutionCompleteAfter() {
            var events = new ArrayList<String>();
            var listener = new ExecutionEventListener() {
                @Override
                public void onExecutionStart(ExecutionModel<?> model) {
                    events.add("start");
                }
                @Override
                public void onExecutionComplete(ExecutionResult result, Duration executionDuration,
                                                int iterationCount) {
                    events.add("complete:" + result.getClass().getSimpleName());
                }
                @Override
                public void onAgentDispatched(AgentRef agent) {
                    events.add("dispatch");
                }
            };

            var agent = AgentRef.external((Object input) ->
                    CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
            var candidate = new RoutingCandidate(agent, null);

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    new io.casehub.agency.orchestration.activation.OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(1),
                    () -> List.of(candidate),
                    FailurePolicy.defaults(),
                    List.of(listener), "test");

            new OrchestratedDriver<String>().execute(model, "ctx").await().indefinitely();

            assertThat(events.get(0)).isEqualTo("start");
            assertThat(events.get(events.size() - 1)).isEqualTo("complete:Completed");
        }

        @Test
        void callsOnExecutionCompleteEvenOnException() {
            var events = new ArrayList<String>();
            var listener = new ExecutionEventListener() {
                @Override
                public void onExecutionComplete(ExecutionResult result, Duration executionDuration,
                                                int iterationCount) {
                    events.add("complete");
                }
            };

            var model = new ExecutionModel<String>(
                    ctx -> { throw new RuntimeException("routing exploded"); },
                    new IdentityDecomposition<>(),
                    new io.casehub.agency.orchestration.activation.OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(1),
                    () -> List.of(),
                    FailurePolicy.defaults(),
                    List.of(listener), "test");

            try {
                new OrchestratedDriver<String>().execute(model, "ctx").await().indefinitely();
            } catch (Exception ignored) {}

            assertThat(events).contains("complete");
        }
    }

    @Nested
    class InvokerIntegration {

        @Test
        void usesProvidedInvokerInsteadOfDefaultDispatch() {
            var invocations = new ArrayList<String>();
            AgentInvoker<String> trackingInvoker = (agent, state) -> {
                invocations.add("invoked:" + state);
                return Uni.createFrom().item(AgentResult.success(agent, "from-invoker"));
            };

            var agent = AgentRef.external((Object input) ->
                    CompletableFuture.completedFuture(AgentResult.success(null, "should-not-see")));
            var candidate = new RoutingCandidate(agent, null);

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    new io.casehub.agency.orchestration.activation.OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(1),
                    () -> List.of(candidate),
                    FailurePolicy.defaults(),
                    List.of(), "test");

            var driver = new OrchestratedDriver<>(trackingInvoker);
            var result = driver.execute(model, "mystate").await().indefinitely();

            assertThat(invocations).containsExactly("invoked:mystate");
            assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        }
    }

    @Nested
    class AgentResultDuration {

        @Test
        void invokeAgentRecordsNonZeroDuration() {
            var capturedResults = new ArrayList<AgentResult>();
            var listener = new ExecutionEventListener() {
                @Override
                public void onAgentResult(AgentResult result) {
                    capturedResults.add(result);
                }
            };

            var agent = AgentRef.external((Object input) -> {
                try { new CountDownLatch(1).await(50, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
                return CompletableFuture.completedFuture(AgentResult.success(null, "ok"));
            });
            var candidate = new RoutingCandidate(agent, null);

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    new OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(1),
                    () -> List.of(candidate),
                    FailurePolicy.defaults(),
                    List.of(listener), "test");

            new OrchestratedDriver<String>().execute(model, "ctx").await().indefinitely();

            assertThat(capturedResults).hasSize(1);
            assertThat(capturedResults.get(0).duration()).isGreaterThan(Duration.ZERO);
        }

        @Test
        void failedInvocationStillRecordsDuration() {
            var capturedResults = new ArrayList<AgentResult>();
            var listener = new ExecutionEventListener() {
                @Override
                public void onAgentResult(AgentResult result) {
                    capturedResults.add(result);
                }
            };

            AgentInvoker<String> failingInvoker = (agent, state) -> {
                try { new CountDownLatch(1).await(50, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
                throw new RuntimeException("agent exploded");
            };

            var agent = AgentRef.external((Object input) ->
                    CompletableFuture.completedFuture(AgentResult.success(null, "unused")));
            var candidate = new RoutingCandidate(agent, null);

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    new OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(1),
                    () -> List.of(candidate),
                    FailurePolicy.defaults(),
                    List.of(listener), "test");

            new OrchestratedDriver<>(failingInvoker).execute(model, "ctx").await().indefinitely();

            assertThat(capturedResults).hasSize(1);
            assertThat(capturedResults.get(0).duration()).isGreaterThan(Duration.ZERO);
            assertThat(capturedResults.get(0).status())
                    .isEqualTo(AgentResult.AgentResultStatus.FAILURE);
        }
    }

    @Nested
    class EnrichedExecutionComplete {

        @Test
        void onExecutionCompleteReceivesDurationAndIterationCount() {
            var capturedDurations = new ArrayList<Duration>();
            var capturedIterations = new ArrayList<Integer>();
            var listener = new ExecutionEventListener() {
                @Override
                public void onExecutionComplete(ExecutionResult result,
                                                Duration executionDuration,
                                                int iterationCount) {
                    capturedDurations.add(executionDuration);
                    capturedIterations.add(iterationCount);
                }
            };

            var agent = AgentRef.external((Object input) ->
                    CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
            var candidate = new RoutingCandidate(agent, null);

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    new OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(3),
                    () -> List.of(candidate),
                    FailurePolicy.defaults(),
                    List.of(listener), "test");

            new OrchestratedDriver<String>().execute(model, "ctx").await().indefinitely();

            assertThat(capturedDurations).hasSize(1);
            assertThat(capturedDurations.get(0)).isGreaterThan(Duration.ZERO);
            assertThat(capturedIterations).containsExactly(3);
        }
    }

    @Nested
    class ListenerSafety {

        @Test
        void listenerExceptionDoesNotAbortExecution() {
            var throwingListener = new ExecutionEventListener() {
                @Override
                public void onAgentDispatched(AgentRef agent) {
                    throw new RuntimeException("listener exploded");
                }
            };

            var agent = AgentRef.external((Object input) ->
                                                  CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
            var candidate = new RoutingCandidate(agent, null);

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    new OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(1),
                    () -> List.of(candidate),
                    FailurePolicy.defaults(),
                    List.of(throwingListener), "test");

            var result = new OrchestratedDriver<String>()
                                 .execute(model, "ctx").await().indefinitely();

            assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        }

        @Test
        void escalatedResultTransitionsState() {
            var capturedStates = new ArrayList<ExecutionState>();
            var listener = new ExecutionEventListener() {
                @Override
                public void onStateTransition(ExecutionState from, ExecutionState to) {
                    capturedStates.add(to);
                }
            };

            var model = new ExecutionModel<String>(
                    ctx -> new RoutingDecision.Escalate("escalation needed"),
                    new IdentityDecomposition<>(),
                    new OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(1),
                    () -> List.of(),
                    FailurePolicy.defaults(),
                    List.of(listener), "test");

            var result = new OrchestratedDriver<String>()
                                 .execute(model, "ctx").await().indefinitely();

            assertThat(result).isInstanceOf(ExecutionResult.Escalated.class);
            assertThat(capturedStates).anySatisfy(s ->
                                                          assertThat(s).isInstanceOf(ExecutionState.Complete.class));
        }
    }

    @Nested
    class VotingResult {

        @Test
        void votingReturnsAggregationWinnerNotRawResults() {
            var agentA = AgentRef.external((Object input) ->
                                                   CompletableFuture.completedFuture(AgentResult.success(null, "answer-A")));
            var agentB = AgentRef.external((Object input) ->
                                                   CompletableFuture.completedFuture(AgentResult.success(null, "answer-A")));
            var agentC = AgentRef.external((Object input) ->
                                                   CompletableFuture.completedFuture(AgentResult.success(null, "answer-B")));

            var model = new io.casehub.agency.orchestration.pattern.VotingBuilder<String>()
                                .evaluators(agentA, agentB, agentC)
                                .build();

            var result = new OrchestratedDriver<String>()
                                 .execute(model, "ctx").await().indefinitely();

            assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
            var completed = (ExecutionResult.Completed) result;
            assertThat(completed.result()).isEqualTo("answer-A");
        }
    }

    @Nested
    class SupervisorDone {

        @Test
        void routingDoneCompletesSuccessfully() {
            var model = new ExecutionModel<String>(
                    ctx -> new RoutingDecision.Done("task complete"),
                    new IdentityDecomposition<>(),
                    new OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(10),
                    () -> List.of(),
                    FailurePolicy.defaults(),
                    List.of(), "test");

            var result = new OrchestratedDriver<String>()
                                 .execute(model, "ctx").await().indefinitely();

            assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
            assertThat(((ExecutionResult.Completed) result).result()).isEqualTo("task complete");
        }
    }

    @Nested
    class AgentRetry {

        @Test
        void retriesFailedAgentUpToMaxRetries() {
            var invocationCount = new java.util.concurrent.atomic.AtomicInteger(0);
            AgentInvoker<String> failThenSucceed = (agent, state) -> {
                int attempt = invocationCount.incrementAndGet();
                if (attempt <= 2) {
                    throw new RuntimeException("transient failure");
                }
                return Uni.createFrom().item(AgentResult.success(agent, "recovered"));
            };

            var agent = AgentRef.external((Object input) ->
                                                  CompletableFuture.completedFuture(AgentResult.success(null, "unused")));
            var candidate = new RoutingCandidate(agent, null);

            var retryPolicy = new FailurePolicy(
                    FailurePolicy.RoutingFailureAction.FAIL,
                    FailurePolicy.AggregationFailureAction.FAIL,
                    new FailurePolicy.AgentRetryPolicy(3, Duration.ofMillis(1),
                                                       FailurePolicy.BackoffStrategy.FIXED,
                                                       FailurePolicy.AgentFailureAction.FAIL));

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    new OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(1),
                    () -> List.of(candidate),
                    retryPolicy,
                    List.of(), "test");

            var result = new OrchestratedDriver<>(failThenSucceed)
                                 .execute(model, "ctx").await().indefinitely();

            assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
            assertThat(invocationCount.get()).isEqualTo(3);
        }

        @Test
        void exhaustedRetriesAppliesOnExhaustedFail() {
            AgentInvoker<String> alwaysFail = (agent, state) -> {
                throw new RuntimeException("permanent failure");
            };

            var agent = AgentRef.external((Object input) ->
                                                  CompletableFuture.completedFuture(AgentResult.success(null, "unused")));
            var candidate = new RoutingCandidate(agent, null);

            var retryPolicy = new FailurePolicy(
                    FailurePolicy.RoutingFailureAction.FAIL,
                    FailurePolicy.AggregationFailureAction.FAIL,
                    new FailurePolicy.AgentRetryPolicy(2, Duration.ofMillis(1),
                                                       FailurePolicy.BackoffStrategy.FIXED,
                                                       FailurePolicy.AgentFailureAction.FAIL));

            var model = new ExecutionModel<String>(
                    new FirstMatchRouting<>(c -> true),
                    new IdentityDecomposition<>(),
                    new OnExplicitDispatch<>(),
                    new PassThrough<>(),
                    new MaxIterationsTermination<>(1),
                    () -> List.of(candidate),
                    retryPolicy,
                    List.of(), "test");

            var result = new OrchestratedDriver<>(alwaysFail)
                                 .execute(model, "ctx").await().indefinitely();

            assertThat(result).isInstanceOf(ExecutionResult.Failed.class);
        }
    }

    @Nested
    class AggregationDeadlock {

        @Test
        void deadlockedAggregationWithEscalatePolicy() {
            var agent1 = AgentRef.external((Object input) ->
                                                   CompletableFuture.completedFuture(AgentResult.success(null, "A")));
            var agent2 = AgentRef.external((Object input) ->
                                                   CompletableFuture.completedFuture(AgentResult.success(null, "B")));

            var model = new io.casehub.agency.orchestration.pattern.VotingBuilder<String>()
                                .evaluators(agent1, agent2)
                                .onDeadlock(FailurePolicy.AggregationFailureAction.ESCALATE)
                                .build();

            var result = new OrchestratedDriver<String>()
                                 .execute(model, "ctx").await().indefinitely();

            assertThat(result).isInstanceOf(ExecutionResult.Escalated.class);
        }
    }
}
