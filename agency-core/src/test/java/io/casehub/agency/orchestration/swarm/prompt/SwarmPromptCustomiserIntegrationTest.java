package io.casehub.agency.orchestration.swarm.prompt;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.optimisation.prompt.SystemPromptCustomiser;
import io.casehub.agency.orchestration.aggregation.AggregationContext;
import io.casehub.agency.orchestration.aggregation.AggregationResult;
import io.casehub.agency.orchestration.swarm.CollectiveReasoningAggregation;
import io.casehub.agency.orchestration.swarm.SwarmContext;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SwarmPromptCustomiserIntegrationTest {

    private ChatModel chatModel;

    @BeforeEach
    void setUp() {
        chatModel = mock(ChatModel.class);
    }

    @Test
    void collectiveReasoning_appliesCustomiser() {
        mockLlmResponse("""
                {"agreements":["ok"],"disagreements":[],"complementaryObservations":[],"confidence":0.9,"minorityViewpoints":[]}
                """);

        SystemPromptCustomiser customiser = (base, sigId, slot) ->
                base + "\n\nADDITIONAL: focus on statistical patterns";

        var aggregation = new CollectiveReasoningAggregation(chatModel, customiser);
        var results = List.of(agentResult("analyst", "findings"));
        aggregation.aggregate(results, new AggregationContext<>(new SwarmContext()));

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture());
        var sysText = captor.getValue().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage)
                .map(m -> ((dev.langchain4j.data.message.SystemMessage) m).text())
                .findFirst().orElse("");
        assertThat(sysText).contains("ADDITIONAL: focus on statistical patterns");
    }

    @Test
    void collectiveReasoning_worksWithoutCustomiser() {
        mockLlmResponse("""
                {"agreements":["ok"],"disagreements":[],"complementaryObservations":[],"confidence":0.9,"minorityViewpoints":[]}
                """);

        var aggregation = new CollectiveReasoningAggregation(chatModel);
        var results = List.of(agentResult("analyst", "findings"));
        var result = aggregation.aggregate(results, new AggregationContext<>(new SwarmContext()));

        assertThat(result).isInstanceOf(AggregationResult.Resolved.class);
    }

    @Test
    void collectiveReasoning_customiserReceivesCorrectSignatureId() {
        mockLlmResponse("""
                {"agreements":[],"disagreements":[],"complementaryObservations":[],"confidence":0.5,"minorityViewpoints":[]}
                """);

        SystemPromptCustomiser customiser = mock(SystemPromptCustomiser.class);
        when(customiser.customise(any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

        var aggregation = new CollectiveReasoningAggregation(chatModel, customiser);
        aggregation.aggregate(List.of(agentResult("a", "x")), new AggregationContext<>(new SwarmContext()));

        verify(customiser).customise(any(), eq("swarm-collective-reasoning"), eq("control"));
    }

    @Test
    void collectiveReasoning_usesSetVariantSlot() {
        mockLlmResponse("""
                {"agreements":[],"disagreements":[],"complementaryObservations":[],"confidence":0.5,"minorityViewpoints":[]}
                """);

        SystemPromptCustomiser customiser = mock(SystemPromptCustomiser.class);
        when(customiser.customise(any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

        var aggregation = new CollectiveReasoningAggregation(chatModel, customiser);
        aggregation.setVariantSlot("experiment");
        aggregation.aggregate(List.of(agentResult("a", "x")), new AggregationContext<>(new SwarmContext()));

        verify(customiser).customise(any(), eq("swarm-collective-reasoning"), eq("experiment"));
    }

    @Test
    void builder_passesCustomiserToAggregation() {
        mockLlmResponse("""
                        {"agreements":["built"],"disagreements":[],"complementaryObservations":[],"confidence":0.8,"minorityViewpoints":[]}
                        """);

        SystemPromptCustomiser customiser = mock(SystemPromptCustomiser.class);
        when(customiser.customise(any(), any(), any())).thenAnswer(inv ->
                                                                           inv.getArgument(0) + "\n\nBUILDER_WIRED");

        var topology = new io.casehub.agency.orchestration.swarm.SwarmCoordinatorBuilder()
                               .chatModel(chatModel)
                               .promptCustomiser(customiser)
                               .candidateSupplier(java.util.List::of)
                               .buildTopology();

        var results = List.of(agentResult("agent1", "output1"));
        topology.aggregationStrategy().aggregate(results, new AggregationContext<>(new SwarmContext()));

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture());
        var sysText = captor.getValue().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage)
                .map(m -> ((dev.langchain4j.data.message.SystemMessage) m).text())
                .findFirst().orElse("");
        assertThat(sysText).contains("BUILDER_WIRED");
    }

    private void mockLlmResponse(String json) {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage(json)).build());
    }

    private AgentResult agentResult(String name, String output) {
        var ref = AgentRef.external(name, x ->
                CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
        return AgentResult.success(ref, output);
    }
}
