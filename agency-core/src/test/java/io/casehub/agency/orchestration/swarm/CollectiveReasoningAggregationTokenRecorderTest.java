package io.casehub.agency.orchestration.swarm;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

class CollectiveReasoningAggregationTokenRecorderTest {

    @Test
    void setTokenRecorder_accepts_null() {
        var aggregation = new CollectiveReasoningAggregation(noOpProvider());
        aggregation.setTokenRecorder(null);
    }

    @Test
    void setTokenRecorder_accepts_consumer() {
        var aggregation = new CollectiveReasoningAggregation(noOpProvider());
        var recorded = new AtomicLong(0);
        aggregation.setTokenRecorder(recorded::addAndGet);
    }

    private static ChatModel noOpProvider() {
        return org.mockito.Mockito.mock(ChatModel.class);
    }
}
