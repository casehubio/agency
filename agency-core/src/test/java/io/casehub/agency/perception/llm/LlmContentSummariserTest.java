package io.casehub.agency.perception.llm;

import io.casehub.agency.summarisation.SummaryMode;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.casehub.qhorus.api.spi.SummaryResult;
import io.smallrye.mutiny.Multi;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LlmContentSummariserTest {

    private final ChatModel agentProvider = mock(ChatModel.class);

    @Test
    void editMode_sendsCurrentSummaryAndItems() {
        var summariser = new LlmContentSummariser<>(
                agentProvider, Object::toString, SummaryMode.EDIT);

        when(agentProvider.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage("Updated.")).build());

        var prev = new SummaryResult("Prior summary.", Map.of("tier", "grouped"));
        var result = summariser.summarise(List.of("item-1", "item-2"), prev)
                .toCompletableFuture().join();

        assertThat(result.text()).isEqualTo("Updated.");
        assertThat(result.annotations())
                .containsEntry("tier", "synthesised")
                .containsEntry("itemCount", "2");

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(agentProvider).chat(captor.capture());
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage).map(m -> ((dev.langchain4j.data.message.SystemMessage)m).text()).findFirst().orElse("")).contains("rewrite");
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.UserMessage).map(m -> ((dev.langchain4j.data.message.UserMessage)m).singleText()).findFirst().orElse("")).contains("Prior summary.");
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.UserMessage).map(m -> ((dev.langchain4j.data.message.UserMessage)m).singleText()).findFirst().orElse("")).contains("item-1");
    }

    @Test
    void appendMode_doesNotInstructRewrite() {
        var summariser = new LlmContentSummariser<>(
                agentProvider, Object::toString, SummaryMode.APPEND);
        when(agentProvider.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage("Appended.")).build());

        summariser.summarise(List.of("x"), null).toCompletableFuture().join();

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(agentProvider).chat(captor.capture());
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage).map(m -> ((dev.langchain4j.data.message.SystemMessage)m).text()).findFirst().orElse("")).contains("Do not modify");
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage).map(m -> ((dev.langchain4j.data.message.SystemMessage)m).text()).findFirst().orElse("")).doesNotContain("rewrite");
    }

    @Test
    void preamble_includedInPrompt() {
        var summariser = new LlmContentSummariser<>(
                agentProvider, Object::toString, SummaryMode.EDIT, "Channel: design-review");
        when(agentProvider.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage("Done.")).build());

        summariser.summarise(List.of("item"), null).toCompletableFuture().join();

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(agentProvider).chat(captor.capture());
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.UserMessage).map(m -> ((dev.langchain4j.data.message.UserMessage)m).singleText()).findFirst().orElse("")).startsWith("Channel: design-review");
    }

    @Test
    void nullPrevious_omitsSummarySection() {
        var summariser = new LlmContentSummariser<>(
                agentProvider, Object::toString, SummaryMode.EDIT);
        when(agentProvider.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage("Fresh.")).build());

        summariser.summarise(List.of("item"), null).toCompletableFuture().join();

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(agentProvider).chat(captor.capture());
        assertThat(captor.getValue().messages().stream().filter(m -> m instanceof dev.langchain4j.data.message.UserMessage).map(m -> ((dev.langchain4j.data.message.UserMessage)m).singleText()).findFirst().orElse("")).doesNotContain("Current summary:");
    }

    @Test
    void propagatesPreviousAnnotations() {
        var summariser = new LlmContentSummariser<>(
                agentProvider, Object::toString, SummaryMode.EDIT);
        when(agentProvider.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage("result")).build());

        var prev = new SummaryResult("text", Map.of("domain", "medical"));
        var result = summariser.summarise(List.of("item"), prev)
                .toCompletableFuture().join();

        assertThat(result.annotations())
                .containsEntry("domain", "medical")
                .containsEntry("tier", "synthesised");
    }

    @Test
    void agentProviderFailure_propagates() {
        var summariser = new LlmContentSummariser<>(
                agentProvider, Object::toString, SummaryMode.EDIT);
        when(agentProvider.chat(any(ChatRequest.class)))
                .thenThrow(new RuntimeException("LLM unavailable"));

        assertThatThrownBy(() -> summariser.summarise(List.of("item"), null)
                .toCompletableFuture().join())
                .hasCauseInstanceOf(RuntimeException.class)
                .hasMessageContaining("LLM unavailable");
    }

    @Test
    void appendMode_llmResponseBecomesNewSummary() {
        var summariser = new LlmContentSummariser<>(
                agentProvider, Object::toString, SummaryMode.APPEND);
        when(agentProvider.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage("Previous text. New addition.")).build());

        var prev = new SummaryResult("Previous text.", Map.of());
        var result = summariser.summarise(List.of("new item"), prev)
                               .toCompletableFuture().join();

        // The LLM is prompted with the previous summary and instructed to append.
        // The returned text replaces the summary — the LLM is expected to include
        // the previous portion in its response. This is by design, not a bug (D25).
        assertThat(result.text()).isEqualTo("Previous text. New addition.");
    }

}
