package io.casehub.agency.orchestration.pattern;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.execution.ExecutionResult;
import io.casehub.agency.orchestration.termination.JudgeConvergence;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.casehub.agency.orchestration.termination.TerminationCondition;
import io.casehub.agency.orchestration.termination.TerminationDecision;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static io.casehub.agency.orchestration.pattern.Patterns.debate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DebateBuilderTest {

    @Test
    void executesDebateRounds() {
        var critic = AgentRef.external((Object i) ->
                CompletableFuture.completedFuture(AgentResult.success(null, "critique")));
        var advocate = AgentRef.external((Object i) ->
                CompletableFuture.completedFuture(AgentResult.success(null, "support")));

        var result = debate()
                .debaters(critic, advocate)
                .maxRounds(3)
                .execute("state").await().indefinitely();

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
    }

    @Test
    void judgeTerminatesDebateOnConvergence() {
        var log = new ArrayList<String>();
        var callCount = new AtomicInteger();
        var optimist = AgentRef.external((Object in) -> {
            log.add("optimist");
            return CompletableFuture.completedFuture(AgentResult.success(null, "approve"));
        });
        var pessimist = AgentRef.external((Object in) -> {
            log.add("pessimist");
            return CompletableFuture.completedFuture(AgentResult.success(null, "approve"));
        });
        // Judge declines on first call (let both debaters run), converges on second
        var judge = AgentRef.external((List<AgentResult> results) -> {
            log.add("judge");
            if (callCount.incrementAndGet() < 2) {
                return CompletableFuture.completedFuture(AgentResult.declined(null, "not yet"));
            }
            return CompletableFuture.completedFuture(AgentResult.success(null, "CONVERGED"));
        });

        var result = Patterns.<Object>debate()
                .debaters(optimist, pessimist)
                .judge(judge)
                .maxRounds(10)
                .task("review PR")
                .execute("review")
                .await().indefinitely();

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        assertThat(((ExecutionResult.Completed) result).result()).isEqualTo("CONVERGED");
        assertThat(log).contains("optimist", "pessimist", "judge");
    }

    @Test
    void judgeAndConvergenceAreMutuallyExclusive() {
        var judge = AgentRef.external((List<AgentResult> r) ->
                CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
        assertThatThrownBy(() -> Patterns.debate()
                .judge(judge)
                .convergence(new MaxIterationsTermination<>(5))
                .build())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void judgeWithMaxRoundsWithoutConvergenceUsesJudgeConvergence() {
        var debater = AgentRef.external((Object in) ->
                                                CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
        var judge = AgentRef.external((List<AgentResult> r) ->
                                              CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
        var model = Patterns.debate()
                            .debaters(debater)
                            .maxRounds(10)
                            .judge(judge)
                            .build();
        assertThat(model.termination()).isInstanceOf(JudgeConvergence.class);
    }

    @Test
    void convergenceThenMaxRoundsPreservesBoth() {
        var convergenceEvaluated = new AtomicBoolean(false);
        var debater = AgentRef.external((Object in) ->
                                                CompletableFuture.completedFuture(AgentResult.success(null, "ok")));

        TerminationCondition<Object> convergence = ctx -> {
            convergenceEvaluated.set(true);
            return TerminationDecision.Continue.INSTANCE;
        };

        // convergence first, then maxRounds — convergence must survive
        var result = Patterns.<Object>debate()
                             .debaters(debater)
                             .convergence(convergence)
                             .maxRounds(2)
                             .execute("ctx").await().indefinitely();

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        assertThat(convergenceEvaluated.get()).isTrue();
    }

}
