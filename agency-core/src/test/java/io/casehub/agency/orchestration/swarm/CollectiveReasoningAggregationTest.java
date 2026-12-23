package io.casehub.agency.orchestration.swarm;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.aggregation.AggregationContext;
import io.casehub.agency.orchestration.aggregation.AggregationResult;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CollectiveReasoningAggregationTest {

    private ChatModel chatModel;

    @BeforeEach
    void setUp() {
        chatModel = mock(ChatModel.class);
    }

    @Test
    void aggregate_synthesisesMultipleResults() {
        mockLlmResponse("""
                {"agreements":["common finding"],"disagreements":["disputed point"],
                 "complementaryObservations":["unique insight"],"confidence":0.85,
                 "minorityViewpoints":["alternative view"]}
                """);

        var aggregation = new CollectiveReasoningAggregation(chatModel);
        var results = List.of(
                agentResult("analyst", "Analysis: trend A detected"),
                agentResult("responder", "Remediation: trend B observed"));

        var result = aggregation.aggregate(results, new AggregationContext<>(new SwarmContext()));
        assertThat(result).isInstanceOf(AggregationResult.Resolved.class);
        var state = (SwarmAggregationState) ((AggregationResult.Resolved) result).value();
        assertThat(state.agreements()).containsExactly("common finding");
        assertThat(state.disagreements()).containsExactly("disputed point");
        assertThat(state.complementaryObservations()).containsExactly("unique insight");
        assertThat(state.confidence()).isEqualTo(0.85);
        assertThat(state.minorityViewpoints()).containsExactly("alternative view");
    }

    @Test
    void aggregate_fallsBackOnLlmFailure() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("LLM unavailable"));

        var aggregation = new CollectiveReasoningAggregation(chatModel);
        var results = List.of(agentResult("analyst", "some output"));

        var result = aggregation.aggregate(results, new AggregationContext<>(new SwarmContext()));
        assertThat(result).isInstanceOf(AggregationResult.Resolved.class);
        var state = (SwarmAggregationState) ((AggregationResult.Resolved) result).value();
        assertThat(state.agreements()).isNotEmpty();
        assertThat(state.confidence()).isEqualTo(0.0);
    }

    @Test
    void aggregate_fallsBackWhenBudgetExhausted() {
        var pool = new io.casehub.platform.agent.budget.AutonomyBudgetPool(
                new io.casehub.platform.agent.budget.AutonomyBudgetPolicy(1, 500_000, 0.0, 1, 500_000), "test");
        pool.tryAcquire(io.casehub.platform.agent.budget.BudgetPriority.RESERVED);

        var aggregation = new CollectiveReasoningAggregation(chatModel);
        aggregation.setBudgetPool(pool);

        var results = List.of(
                agentResult("analyst", "Analysis: trend A"),
                agentResult("responder", "Remediation: trend B"));

        var result = aggregation.aggregate(results, new AggregationContext<>(new SwarmContext()));
        assertThat(result).isInstanceOf(AggregationResult.Resolved.class);
        var state = (SwarmAggregationState) ((AggregationResult.Resolved) result).value();
        assertThat(state.confidence()).isEqualTo(0.0);
        assertThat(state.agreements()).hasSize(2);
        org.mockito.Mockito.verifyNoInteractions(chatModel);
    }


    @Test
    void aggregate_emptyResultsReturnsEmpty() {
        var aggregation = new CollectiveReasoningAggregation(chatModel);
        var result = aggregation.aggregate(List.of(), new AggregationContext<>(new SwarmContext()));
        assertThat(result).isInstanceOf(AggregationResult.Resolved.class);
        var state = (SwarmAggregationState) ((AggregationResult.Resolved) result).value();
        assertThat(state.agreements()).isEmpty();
        assertThat(state.confidence()).isEqualTo(0.0);
    }

    private void mockLlmResponse(String json) {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage(json)).build());
    }

    private AgentResult agentResult(String name, String output) {
        var ref = AgentRef.external(name, x ->
                java.util.concurrent.CompletableFuture.completedFuture(
                        AgentResult.success(null, "ok")));
        return AgentResult.success(ref, output);
    }
}
