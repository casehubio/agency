package io.casehub.agency.orchestration.termination;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.execution.AgentInvoker;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JudgeConvergenceTest {

    @Test
    void convergesWhenJudgeReturnsSuccess() {
        var judge = AgentRef.external((List<AgentResult> results) ->
                CompletableFuture.completedFuture(AgentResult.success(null, "CONVERGED")));

        var termination = new JudgeConvergence<String>(judge, 10);
        var context = new TerminationContext<>("state", 2, Duration.ZERO, List.of(
                AgentResult.success(null, "position A"),
                AgentResult.success(null, "position B")));

        var decision = termination.evaluate(context);
        assertThat(decision).isInstanceOf(TerminationDecision.Complete.class);
        assertThat(((TerminationDecision.Complete) decision).result()).isEqualTo("CONVERGED");
    }

    @Test
    void continuesWhenJudgeReturnsDeclined() {
        var judge = AgentRef.external((List<AgentResult> results) ->
                CompletableFuture.completedFuture(AgentResult.declined(null, "still diverging")));

        var termination = new JudgeConvergence<String>(judge, 10);
        var context = new TerminationContext<>("state", 1, Duration.ZERO, List.of());

        var decision = termination.evaluate(context);
        assertThat(decision).isInstanceOf(TerminationDecision.Continue.class);
    }

    @Test
    void safetyCapTerminatesAtMaxIterations() {
        var judge = AgentRef.external((List<AgentResult> results) ->
                CompletableFuture.completedFuture(AgentResult.declined(null, "never converges")));

        var termination = new JudgeConvergence<String>(judge, 3);
        var context = new TerminationContext<>("state", 3, Duration.ZERO, List.of());

        var decision = termination.evaluate(context);
        assertThat(decision).isInstanceOf(TerminationDecision.Complete.class);
    }

    @Test
    void convenienceConstructorRejectsNonExternalAgent() {
        var worker = io.casehub.worker.api.Worker.builder()
                .name("judge").capabilityName("judge")
                .function(io.casehub.worker.api.WorkerFunction.NONE).build();
        assertThatThrownBy(() -> new JudgeConvergence<>(AgentRef.worker(worker), 10))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void judgeExceptionReturnsContinueInsteadOfPropagating() {
        var judge = AgentRef.external((Object i) -> CompletableFuture.completedFuture(AgentResult.success(null, "unused")));
        AgentInvoker<List<AgentResult>> failingInvoker = (agent, state) -> {
            throw new RuntimeException("judge exploded");
        };

        var convergence = new JudgeConvergence<String>(
                judge, failingInvoker, 10, r -> r.status() == AgentResult.AgentResultStatus.SUCCESS);

        var result = AgentResult.success(
                AgentRef.external((Object i) -> CompletableFuture.completedFuture(AgentResult.success(null, "unused"))), "some output");
        var ctx = new TerminationContext<>("state", 1, Duration.ZERO, List.of(result));

        var decision = convergence.evaluate(ctx);

        assertThat(decision).isInstanceOf(TerminationDecision.Continue.class);
    }

    @Test
    void roundGatingSkipsJudgeUntilFullRound() {
        var invokeCount = new AtomicInteger(0);
        var judge       = AgentRef.external((Object i) -> CompletableFuture.completedFuture(AgentResult.success(null, "unused")));
        AgentInvoker<List<AgentResult>> countingInvoker = (agent, state) -> {
            invokeCount.incrementAndGet();
            return Uni.createFrom().item(AgentResult.success(agent, "continue"));
        };

        var convergence = new JudgeConvergence<String>(
                judge, countingInvoker, 10,
                r -> false, 3);

        var debater = AgentRef.external((Object i) -> CompletableFuture.completedFuture(AgentResult.success(null, "unused")));
        var r1      = AgentResult.success(debater, "output1");
        var r2      = AgentResult.success(debater, "output2");
        var r3      = AgentResult.success(debater, "output3");

        convergence.evaluate(new TerminationContext<>("state", 1, Duration.ZERO, List.of(r1)));
        assertThat(invokeCount.get()).isEqualTo(0);

        convergence.evaluate(new TerminationContext<>("state", 2, Duration.ZERO, List.of(r1, r2)));
        assertThat(invokeCount.get()).isEqualTo(0);

        convergence.evaluate(new TerminationContext<>("state", 3, Duration.ZERO, List.of(r1, r2, r3)));
        assertThat(invokeCount.get()).isEqualTo(1);
    }
}
