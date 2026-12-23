package io.casehub.agency.orchestration.topology;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public final class TestAgentProviders {
    private TestAgentProviders() {}

    public static ChatModel noOp() {
        return mock(ChatModel.class);
    }

    static ChatModel returning(String response) {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(new AiMessage(response)).build());
        return model;
    }

    static ChatModel failing() {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("LLM unavailable"));
        return model;
    }

    static ChatModel counting(java.util.concurrent.atomic.AtomicInteger counter, String response) {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(any(ChatRequest.class))).thenAnswer(inv -> {
            counter.incrementAndGet();
            return ChatResponse.builder().aiMessage(new AiMessage(response)).build();
        });
        return model;
    }
}
