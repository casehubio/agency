package io.casehub.agency.stigmergy.llm;

import io.casehub.agency.perception.observation.ObservationRenderer;
import io.casehub.agency.perception.observation.ObservationResult;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.smallrye.mutiny.Multi;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmSummarisersTest {

    @Test
    void observation_producesLlmObservationResult() throws Exception {
        var agentProvider = mock(ChatModel.class);
        var json = """
            {"observations":[{"patternId":"test","confidence":0.9,"evidence":[],"derivedFrom":[],"details":{},"reasoning":"found it"}]}
            """;
        when(agentProvider.chat(any(ChatRequest.class))).thenReturn(
            ChatResponse.builder().aiMessage(new AiMessage(json)).build());

        ObservationRenderer<String> renderer = (events, obsCtx) ->
            CompletableFuture.completedFuture(
                new ObservationResult("rendered text", List.of(), events.size(), 0, null));

        var summariser = LlmSummarisers.observation(
            agentProvider,
            "Test system prompt",
            LlmInvocationPolicy.of(
                Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30)),
            renderer,
            Executors.newVirtualThreadPerTaskExecutor());

        var result = summariser.summarise(List.of("event1"), null)
            .toCompletableFuture().get(10, TimeUnit.SECONDS);

        assertThat(result).isNotNull();
        assertThat(result.observations()).hasSize(1);
        assertThat(result.observations().get(0).patternId()).isEqualTo("test");
        assertThat(result.rawObservations()).hasSize(1);
        assertThat(result.rawObservations().get(0).reasoning()).isEqualTo("found it");
    }

    @Test
    void observation_returnsEmptyOnParseError() throws Exception {
        var agentProvider = mock(ChatModel.class);
        when(agentProvider.chat(any(ChatRequest.class))).thenReturn(
            ChatResponse.builder().aiMessage(new AiMessage("not valid json at all")).build());

        ObservationRenderer<String> renderer = (events, obsCtx) ->
            CompletableFuture.completedFuture(
                new ObservationResult("rendered", List.of(), events.size(), 0, null));

        var summariser = LlmSummarisers.observation(
            agentProvider,
            "Test prompt",
            LlmInvocationPolicy.of(
                Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30)),
            renderer,
            Executors.newVirtualThreadPerTaskExecutor());

        var result = summariser.summarise(List.of("event1"), null)
            .toCompletableFuture().get(10, TimeUnit.SECONDS);

        assertThat(result).isNotNull();
        assertThat(result.observations()).isEmpty();
        assertThat(result.rawObservations()).isEmpty();
    }

    @Test
    void observation_returnsEmptyOnAgentError() throws Exception {
        var agentProvider = mock(ChatModel.class);
        when(agentProvider.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("provider down"));

        ObservationRenderer<String> renderer = (events, obsCtx) ->
            CompletableFuture.completedFuture(
                new ObservationResult("rendered", List.of(), events.size(), 0, null));

        var summariser = LlmSummarisers.observation(
            agentProvider,
            "Test prompt",
            LlmInvocationPolicy.of(
                Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30)),
            renderer,
            Executors.newVirtualThreadPerTaskExecutor());

        var result = summariser.summarise(List.of("event1"), null)
            .toCompletableFuture().get(10, TimeUnit.SECONDS);

        assertThat(result).isNotNull();
        assertThat(result.observations()).isEmpty();
    }

    @Test
    void combined_returnsObservationsAndActions() throws Exception {
        var agentProvider = mock(ChatModel.class);
        var json = """
                           {"observations":[{"patternId":"pattern-1","confidence":0.9,"evidence":["e1"],"derivedFrom":[],"details":{},"reasoning":"found it"}],\
                   "actions":[{"actionType":"DepositSignal","parameters":{"name":"alert","strength":0.8},"justifyingPatternIds":["pattern-1"],"confidence":0.85,"reasoning":"alert needed"}]}
                   """;
        when(agentProvider.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(new AiMessage(json)).build());

        ObservationRenderer<String> renderer = (events, obsCtx) ->
                                                       CompletableFuture.completedFuture(
                                                               new ObservationResult("rendered", List.of(), events.size(), 0, null));

        var summariser = LlmSummarisers.<String>combined(
                agentProvider,
                "Test system prompt",
                LlmInvocationPolicy.of(
                        Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30)),
                renderer,
                Executors.newVirtualThreadPerTaskExecutor());

        var result = summariser.summarise(List.of("event-1"), null)
                               .toCompletableFuture().get(10, TimeUnit.SECONDS);

        assertThat(result.observations()).hasSize(1);
        assertThat(result.observations().get(0).patternId()).isEqualTo("pattern-1");
        assertThat(result.recommendedActions()).hasSize(1);
        assertThat(result.recommendedActions().get(0).confidence()).isEqualTo(0.85);
    }

}
