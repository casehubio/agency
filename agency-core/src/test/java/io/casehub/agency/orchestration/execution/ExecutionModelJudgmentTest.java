package io.casehub.agency.orchestration.execution;

import static org.assertj.core.api.Assertions.assertThat;

import io.casehub.api.spi.judgment.CallerIdentity;
import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.deliberation.judgment.JudgmentDecision;
import io.casehub.agency.deliberation.judgment.JudgmentPhase;
import io.casehub.agency.orchestration.routing.FirstMatchRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ExecutionModelJudgmentTest {

    @Test
    void nullJudgment_loopBehavesAsToday() {
        var agent = AgentRef.external("a", ctx -> CompletableFuture.completedFuture(
            AgentResult.success(null, "done")));
        var model = new ExecutionModel<>(
            new FirstMatchRouting<>(c -> true),
            new IdentityDecomposition<>(),
            new OnExplicitDispatch<>(),
            new PassThrough<>(),
            new MaxIterationsTermination<>(1),
            () -> List.of(new RoutingCandidate(agent, null)),
            FailurePolicy.defaults(),
            List.of(),
            "test",
            PatternType.SUPERVISOR);

        assertThat(model.judgment()).isNull();
        var driver = new OrchestratedDriver<>();
        var result = driver.execute(model, "ctx").await().indefinitely();
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
    }

    @Test
    void approvedJudgment_proceedsToTermination() {
        var agent = AgentRef.external("a", ctx -> CompletableFuture.completedFuture(
            AgentResult.success(null, "done")));
        JudgmentPhase<Object> phase = ctx ->
            new JudgmentDecision.Approved("ok", List.of(), CallerIdentity.of("test", "llm"));

        var model = new ExecutionModel<>(
            new FirstMatchRouting<>(c -> true),
            new IdentityDecomposition<>(),
            new OnExplicitDispatch<>(),
            new PassThrough<>(),
            new MaxIterationsTermination<>(1),
            () -> List.of(new RoutingCandidate(agent, null)),
            FailurePolicy.defaults(),
            List.of(),
            "test",
            PatternType.SUPERVISOR,
            null,
            phase);

        var driver = new OrchestratedDriver<>();
        var result = driver.execute(model, "ctx").await().indefinitely();
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
    }

    @Test
    void rejectedJudgment_reIteratesWithFeedback() {
        var callCount = new AtomicInteger(0);
        var agent = AgentRef.external("a", ctx -> CompletableFuture.completedFuture(
            AgentResult.success(null, "attempt-" + callCount.incrementAndGet())));

        var judgmentCalls = new AtomicInteger(0);
        var capturedFeedback = new ArrayList<String>();
        JudgmentPhase<Object> phase = ctx -> {
            int call = judgmentCalls.incrementAndGet();
            capturedFeedback.add(ctx.previousFeedback());
            if (call == 1) {
                return new JudgmentDecision.Rejected("needs more detail", List.of(),
                    CallerIdentity.of("test", "llm"));
            }
            return new JudgmentDecision.Approved("ok", List.of(),
                CallerIdentity.of("test", "llm"));
        };

        var model = new ExecutionModel<>(
            new FirstMatchRouting<>(c -> true),
            new IdentityDecomposition<>(),
            new OnExplicitDispatch<>(),
            new PassThrough<>(),
            new MaxIterationsTermination<>(2),
            () -> List.of(new RoutingCandidate(agent, null)),
            FailurePolicy.defaults(),
            List.of(),
            "test",
            PatternType.SUPERVISOR,
            null,
            phase);

        var driver = new OrchestratedDriver<>();
        var result = driver.execute(model, "ctx").await().indefinitely();
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        assertThat(callCount.get()).isEqualTo(2);
        assertThat(judgmentCalls.get()).isEqualTo(2);
        assertThat(capturedFeedback.get(0)).isNull();
        assertThat(capturedFeedback.get(1)).isEqualTo("needs more detail");
    }

    @Test
    @org.junit.jupiter.api.Timeout(value = 10,
        threadMode = org.junit.jupiter.api.Timeout.ThreadMode.SEPARATE_THREAD)
    void rejectedIterations_areReportedToTerminationListeners() {
        var agent = AgentRef.external("a", ctx -> CompletableFuture.completedFuture(
            AgentResult.success(null, "attempt")));
        JudgmentPhase<Object> phase = ctx ->
            new JudgmentDecision.Rejected("no", List.of(), CallerIdentity.of("test", "llm"));
        var terminations = new ArrayList<String>();
        ExecutionEventListener listener = new ExecutionEventListener() {
            @Override
            public void onTermination(
                    io.casehub.agency.orchestration.termination.TerminationDecision decision) {
                terminations.add(decision.getClass().getSimpleName());
            }
        };

        var model = new ExecutionModel<>(
            new FirstMatchRouting<>(c -> true),
            new IdentityDecomposition<>(),
            new OnExplicitDispatch<>(),
            new PassThrough<>(),
            new MaxIterationsTermination<>(3),
            () -> List.of(new RoutingCandidate(agent, null)),
            FailurePolicy.defaults(),
            List.of(listener),
            "test",
            PatternType.SUPERVISOR,
            null,
            phase);

        new OrchestratedDriver<>().execute(model, "ctx").await().indefinitely();

        // One notification per iteration, as on the non-rejected path: listeners such as
        // checkpointing count iterations from the Continue notifications.
        assertThat(terminations).containsExactly("Continue", "Continue", "Complete");
    }

    @Test
    @org.junit.jupiter.api.Timeout(value = 10,
        threadMode = org.junit.jupiter.api.Timeout.ThreadMode.SEPARATE_THREAD)
    void alwaysRejectingJudgment_isBoundedByTerminationAndFails() {
        var callCount = new AtomicInteger(0);
        var agent = AgentRef.external("a", ctx -> CompletableFuture.completedFuture(
            AgentResult.success(null, "attempt-" + callCount.incrementAndGet())));
        JudgmentPhase<Object> phase = ctx ->
            new JudgmentDecision.Rejected("still not good enough", List.of(),
                CallerIdentity.of("test", "llm"));

        var model = new ExecutionModel<>(
            new FirstMatchRouting<>(c -> true),
            new IdentityDecomposition<>(),
            new OnExplicitDispatch<>(),
            new PassThrough<>(),
            new MaxIterationsTermination<>(3),
            () -> List.of(new RoutingCandidate(agent, null)),
            FailurePolicy.defaults(),
            List.of(),
            "test",
            PatternType.SUPERVISOR,
            null,
            phase);

        var result = new OrchestratedDriver<>().execute(model, "ctx").await().indefinitely();

        assertThat(callCount.get()).isEqualTo(3);
        assertThat(result).isInstanceOf(ExecutionResult.Failed.class);
        assertThat(((ExecutionResult.Failed) result).reason()).contains("still not good enough");
    }

    @Test
    void escalatedJudgment_escalatesExecution() {
        var agent = AgentRef.external("a", ctx -> CompletableFuture.completedFuture(
            AgentResult.success(null, "done")));
        JudgmentPhase<Object> phase = ctx ->
            new JudgmentDecision.Escalated("beyond expertise", CallerIdentity.of("test", "llm"));

        var model = new ExecutionModel<>(
            new FirstMatchRouting<>(c -> true),
            new IdentityDecomposition<>(),
            new OnExplicitDispatch<>(),
            new PassThrough<>(),
            new MaxIterationsTermination<>(5),
            () -> List.of(new RoutingCandidate(agent, null)),
            FailurePolicy.defaults(),
            List.of(),
            "test",
            PatternType.SUPERVISOR,
            null,
            phase);

        var driver = new OrchestratedDriver<>();
        var result = driver.execute(model, "ctx").await().indefinitely();
        assertThat(result).isInstanceOf(ExecutionResult.Escalated.class);
    }

    @Test
    void listener_receivesJudgmentCallbacks() {
        var agent = AgentRef.external("a", ctx -> CompletableFuture.completedFuture(
            AgentResult.success(null, "done")));
        var decisions = new ArrayList<JudgmentDecision>();
        JudgmentPhase<Object> phase = ctx ->
            new JudgmentDecision.Approved("ok", List.of(), CallerIdentity.of("test", "llm"));

        ExecutionEventListener listener = new ExecutionEventListener() {
            @Override
            public void onJudgment(JudgmentDecision decision) {
                decisions.add(decision);
            }
        };

        var model = new ExecutionModel<>(
            new FirstMatchRouting<>(c -> true),
            new IdentityDecomposition<>(),
            new OnExplicitDispatch<>(),
            new PassThrough<>(),
            new MaxIterationsTermination<>(1),
            () -> List.of(new RoutingCandidate(agent, null)),
            FailurePolicy.defaults(),
            List.of(listener),
            "test",
            PatternType.SUPERVISOR,
            null,
            phase);

        var driver = new OrchestratedDriver<>();
        driver.execute(model, "ctx").await().indefinitely();
        assertThat(decisions).hasSize(1);
        assertThat(decisions.get(0)).isInstanceOf(JudgmentDecision.Approved.class);
    }
}
