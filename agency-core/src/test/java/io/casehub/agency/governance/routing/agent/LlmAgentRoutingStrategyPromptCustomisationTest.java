package io.casehub.agency.governance.routing.agent;

import com.fasterxml.jackson.databind.node.NullNode;
import io.casehub.api.spi.routing.AgentCandidate;
import io.casehub.api.spi.routing.AgentHealth;
import io.casehub.api.spi.routing.AgentRoutingContext;
import io.casehub.api.spi.routing.RoutingPromptAssembler;
import io.casehub.agency.optimisation.prompt.SystemPromptCustomiser;
import io.casehub.eidos.api.MatchDegree;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LlmAgentRoutingStrategyPromptCustomisationTest {

    @Mock ChatModel chatModel;

    private AgentRoutingContext context() {
        return new AgentRoutingContext(
                UUID.randomUUID(), "triage", NullNode.instance, "tenant", List.of(), null, null);
    }

    private AgentCandidate candidate(String id) {
        return new AgentCandidate(id, Set.of("triage"), 0, AgentHealth.READY, null, new MatchDegree.None(), null);
    }

    @Test
    void usesCustomisedSystemPromptWhenCustomiserProvided() {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(
                        new AiMessage("{\"agent\": \"agent-a\", \"reason\": \"best fit\"}")).build());

        SystemPromptCustomiser customiser = (base, sigId, slot) ->
                base + "\n\nAlways prefer agents with clinical expertise.";

        var strategy = new LlmAgentRoutingStrategy(chatModel, null, null, null,
                new RoutingPromptAssembler(List.of()), customiser);

        strategy.select(context(), List.of(candidate("agent-a")));

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture());
        var sysText = captor.getValue().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage)
                .map(m -> ((dev.langchain4j.data.message.SystemMessage) m).text())
                .findFirst().orElse("");
        assertThat(sysText)
                .contains("Always prefer agents with clinical expertise.");
    }

    @Test
    void usesDefaultSystemPromptWhenNoCustomiser() {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(
                        new AiMessage("{\"agent\": \"agent-a\", \"reason\": \"best fit\"}")).build());

        var strategy = new LlmAgentRoutingStrategy(chatModel, null, null, null,
                new RoutingPromptAssembler(List.of()), null);

        strategy.select(context(), List.of(candidate("agent-a")));

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture());
        var sysText = captor.getValue().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage)
                .map(m -> ((dev.langchain4j.data.message.SystemMessage) m).text())
                .findFirst().orElse("");
        assertThat(sysText).isEqualTo(RoutingSupport.SYSTEM_PROMPT);
    }
}
