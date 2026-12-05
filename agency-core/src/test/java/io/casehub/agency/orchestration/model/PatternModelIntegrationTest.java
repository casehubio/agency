package io.casehub.agency.orchestration.model;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.execution.ExecutionResult;
import io.casehub.agency.orchestration.execution.OrchestratedDriver;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class PatternModelIntegrationTest {

    @Test
    void compiledSequenceInvokesAllAgents() {
        var invocationCount = new AtomicInteger(0);
        AgentResolver resolver = agent -> AgentRef.external(agent.name(), (Object ctx) -> {
            invocationCount.incrementAndGet();
            return CompletableFuture.completedFuture(
                AgentResult.success(null, "result-" + agent.name()));
        });

        var model = PatternModels.sequence()
            .agents(AgentModel.worker("agent-a"), AgentModel.worker("agent-b"))
            .build();

        var compiler = new PatternModelCompiler(null);
        var executionModel = compiler.compile(model, resolver);

        var driver = new OrchestratedDriver<>();
        var result = driver.execute(executionModel, "test-input").await().indefinitely();

        assertThat(invocationCount.get()).isEqualTo(2);
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
    }

    @Test
    void compiledDebateInvokesDebaters() {
        var invocationCount = new AtomicInteger(0);
        AgentResolver resolver = agent -> AgentRef.external(agent.name(), (Object ctx) -> {
            invocationCount.incrementAndGet();
            return CompletableFuture.completedFuture(
                AgentResult.success(null, "argument-" + agent.name()));
        });

        var model = PatternModels.debate()
            .agents(AgentModel.worker("debater-1"), AgentModel.worker("debater-2"))
            .judge(AgentModel.worker("judge"))
            .maxRounds(2)
            .build();

        var compiler = new PatternModelCompiler(null);
        var executionModel = compiler.compile(model, resolver);

        var driver = new OrchestratedDriver<>();
        var result = driver.execute(executionModel, "topic").await().indefinitely();

        assertThat(invocationCount.get()).isGreaterThanOrEqualTo(2);
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
    }

    @Test
    void compiledParallelInvokesAllConcurrently() {
        var invocationCount = new AtomicInteger(0);
        AgentResolver resolver = agent -> AgentRef.external(agent.name(), (Object ctx) -> {
            invocationCount.incrementAndGet();
            return CompletableFuture.completedFuture(
                AgentResult.success(null, "result-" + agent.name()));
        });

        var model = PatternModels.parallel()
            .agents(AgentModel.worker("p1"), AgentModel.worker("p2"), AgentModel.worker("p3"))
            .build();

        var compiler = new PatternModelCompiler(null);
        var executionModel = compiler.compile(model, resolver);

        var driver = new OrchestratedDriver<>();
        var result = driver.execute(executionModel, "task").await().indefinitely();

        assertThat(invocationCount.get()).isEqualTo(3);
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
    }
}
