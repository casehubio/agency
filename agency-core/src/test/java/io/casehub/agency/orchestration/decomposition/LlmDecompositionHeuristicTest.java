package io.casehub.agency.orchestration.decomposition;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.engine.plan.DecompositionMethod;
import io.casehub.engine.plan.TaskNode;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.smallrye.mutiny.Multi;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmDecompositionHeuristicTest {

    private static AgentRef agent() {
        return AgentRef.external(s -> CompletableFuture.completedFuture(AgentResult.success(null, "ok")));
    }

    private static PrimitiveTask<String> leaf(String id) {
        return new PrimitiveTask<>(id, Instant.now(), id, agent(), null, null);
    }

    private static AgenticDecompositionContext<String> ctx(String state) {
        return new AgenticDecompositionContext<>(state, List.of(), 0);
    }

    private static ChatModel providerReturning(String text) {
        var provider = mock(ChatModel.class);
        when(provider.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage(text)).build());
        return provider;
    }

    private static ChatModel failingProvider() {
        var provider = mock(ChatModel.class);
        when(provider.chat(any(ChatRequest.class)))
                .thenThrow(new RuntimeException("LLM unavailable"));
        return provider;
    }

    @Test
    void parsesWellFormedResponse() {
        var json = """
                [{"method": 1, "score": 0.8}, {"method": 2, "score": 0.3}]
                """;
        var method1 = new DecompositionMethod<String>(s -> true, new SequenceStrategy<>(List.of(leaf("a"), leaf("b"))), null);
        var method2 = new DecompositionMethod<String>(s -> true, new SequenceStrategy<>(List.of(leaf("c"))), null);

        var heuristic = new LlmDecompositionHeuristic<String>(providerReturning(json));
        var methods = List.of(method1, method2);
        var scored = heuristic.evaluate(
                new TaskNode.CompoundTask<String>(java.util.UUID.randomUUID().toString(), "root", methods), methods, ctx("state"));

        assertThat(scored).hasSize(2);
        assertThat(scored.get(0).score()).isEqualTo(0.8);
        assertThat(scored.get(1).score()).isEqualTo(0.3);
    }

    @Test
    void parsesMarkdownFencedResponse() {
        var json = """
                ```json
                [{"method": 1, "score": 0.6}]
                ```
                """;
        var method = new DecompositionMethod<String>(s -> true, new SequenceStrategy<>(List.of(leaf("a"))), null);

        var heuristic = new LlmDecompositionHeuristic<String>(providerReturning(json));
        var methods = List.of(method);
        var scored = heuristic.evaluate(
                new TaskNode.CompoundTask<String>(java.util.UUID.randomUUID().toString(), "root", methods), methods, ctx("state"));

        assertThat(scored).hasSize(1);
        assertThat(scored.get(0).score()).isEqualTo(0.6);
    }

    @Test
    void llmFailure_returnsEqualScores() {
        var method1 = new DecompositionMethod<String>(s -> true, new SequenceStrategy<>(List.of(leaf("a"))), null);
        var method2 = new DecompositionMethod<String>(s -> true, new SequenceStrategy<>(List.of(leaf("b"))), null);

        var heuristic = new LlmDecompositionHeuristic<String>(failingProvider());
        var methods = List.of(method1, method2);
        var scored = heuristic.evaluate(
                new TaskNode.CompoundTask<String>(java.util.UUID.randomUUID().toString(), "root", methods), methods, ctx("state"));

        assertThat(scored).hasSize(2);
        assertThat(scored.get(0).score()).isEqualTo(0.0);
        assertThat(scored.get(1).score()).isEqualTo(0.0);
    }

    @Test
    void stateRendererIntegration() {
        var promptCapture = new AtomicReference<String>();
        var provider = mock(ChatModel.class);
        when(provider.chat(any(ChatRequest.class))).thenAnswer(invocation -> {
            var request = invocation.getArgument(0, ChatRequest.class);
            var userText = request.messages().stream()
                    .filter(m -> m instanceof dev.langchain4j.data.message.UserMessage)
                    .map(m -> ((dev.langchain4j.data.message.UserMessage) m).singleText())
                    .findFirst().orElse("");
            promptCapture.set(userText);
            return ChatResponse.builder().aiMessage(new AiMessage(
                    "[{\"method\": 1, \"score\": 0.5}]")).build();
        });

        var method = new DecompositionMethod<String>(s -> true, new SequenceStrategy<>(List.of(leaf("a"))), null);
        var heuristic = new LlmDecompositionHeuristic<String>(provider, s -> "RENDERED:" + s);
        var methods = List.of(method);
        heuristic.evaluate(new TaskNode.CompoundTask<String>(java.util.UUID.randomUUID().toString(), "goal", methods),
                methods, ctx("my-state"));

        assertThat(promptCapture.get()).contains("RENDERED:my-state");
        assertThat(promptCapture.get()).contains("goal");
    }

    @Test
    void unscoredMethods_defaultToZero() {
        var json = "[{\"method\": 1, \"score\": 0.9}]";
        var method1 = new DecompositionMethod<String>(s -> true, new SequenceStrategy<>(List.of(leaf("a"))), null);
        var method2 = new DecompositionMethod<String>(s -> true, new SequenceStrategy<>(List.of(leaf("b"))), null);

        var heuristic = new LlmDecompositionHeuristic<String>(providerReturning(json));
        var methods = List.of(method1, method2);
        var scored = heuristic.evaluate(
                new TaskNode.CompoundTask<String>(java.util.UUID.randomUUID().toString(), "root", methods), methods, ctx("state"));

        assertThat(scored).hasSize(2);
        assertThat(scored.get(0).score()).isEqualTo(0.9);
        assertThat(scored.get(1).score()).isEqualTo(0.0);
    }
}
