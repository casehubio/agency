package io.casehub.agency.orchestration.decomposition;

import io.casehub.agency.optimisation.prompt.FewShotExample;
import io.casehub.agency.optimisation.prompt.PromptVariant;
import io.casehub.agency.optimisation.prompt.SystemPromptCustomiser;
import io.casehub.agency.optimisation.prompt.VariantSelector;
import io.casehub.agency.optimisation.prompt.runtime.InMemoryPromptVariantStore;
import io.casehub.engine.plan.TaskNode;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.smallrye.mutiny.Multi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LlmDecompositionPromptCustomisationTest {

    @Mock ChatModel agentProvider;

    private void mockLlmResponse(String response) {
        when(agentProvider.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage(response)).build());
    }

    @Test
    void usesCustomisedSystemPromptWhenCustomiserProvided() {
        mockLlmResponse("[]");

        SystemPromptCustomiser customiser = (base, sigId, slot) ->
                base + "\n\nPrefer granular task decomposition.";
        var selector = new VariantSelector(0.0, 5);

        var decomposition = new LlmDecomposition<String>(agentProvider, Object::toString,
                1, customiser, selector, null);

        var goal = new TaskNode.CompoundTask<String>(java.util.UUID.randomUUID().toString(), "analyse", List.of());
        var ctx = new AgenticDecompositionContext<>("state", List.of(), 0, null);

        try {
            decomposition.decompose(goal, ctx);
        } catch (Exception ignored) {}

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(agentProvider).chat(captor.capture());
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage).map(m -> ((dev.langchain4j.data.message.SystemMessage) m).text()).findFirst().orElse(""))
                .contains("Prefer granular task decomposition.");
    }

    @Test
    void appendsFewShotExamplesFromStoreToUserPrompt() {
        mockLlmResponse("[]");

        var store = new InMemoryPromptVariantStore();
        var examples = List.of(
                new FewShotExample("Goal: triage patient",
                        "[{\"agent\":\"dr\",\"task\":\"assess\"}]",
                        "SUCCESS", 0.9, null));
        var variant = new PromptVariant("llm-decomposition", "v1", examples, null, 0.8,
                Instant.now(), null, 0);
        store.store(variant);
        store.activate("llm-decomposition", "v1", "control");

        var selector = new VariantSelector(0.0, 5);
        var decomposition = new LlmDecomposition<String>(agentProvider, Object::toString,
                1, null, selector, store);

        var goal = new TaskNode.CompoundTask<String>(java.util.UUID.randomUUID().toString(), "analyse", List.of());
        var ctx = new AgenticDecompositionContext<>("state", List.of(), 0, null);

        try {
            decomposition.decompose(goal, ctx);
        } catch (Exception ignored) {}

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(agentProvider).chat(captor.capture());
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.UserMessage).map(m -> ((dev.langchain4j.data.message.UserMessage) m).singleText()).findFirst().orElse(""))
                .contains("Goal: triage patient")
                .contains("SUCCESS");
    }

    @Test
    void worksWithoutCustomiserOrStore() {
        mockLlmResponse("[]");

        var decomposition = new LlmDecomposition<String>(agentProvider);

        var goal = new TaskNode.CompoundTask<String>(java.util.UUID.randomUUID().toString(), "analyse", List.of());
        var ctx = new AgenticDecompositionContext<>("state", List.of(), 0, null);

        try {
            decomposition.decompose(goal, ctx);
        } catch (Exception ignored) {}

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(agentProvider).chat(captor.capture());
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage).map(m -> ((dev.langchain4j.data.message.SystemMessage) m).text()).findFirst().orElse("")).doesNotContain("examples");
    }
}
