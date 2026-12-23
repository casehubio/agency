package io.casehub.agency.orchestration.swarm;

import dev.langchain4j.model.chat.ChatModel;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.Mockito.mock;

class SwarmRoutingStrategyTokenRecorderTest {

    @Test
    void setTokenRecorder_accepts_null() {
        var strategy = new SwarmRoutingStrategy(mock(ChatModel.class),
                new SwarmExperienceSection(ExperienceReplayConfig.defaults()), 12);
        strategy.setTokenRecorder(null);
    }

    @Test
    void setTokenRecorder_accepts_consumer() {
        var strategy = new SwarmRoutingStrategy(mock(ChatModel.class),
                new SwarmExperienceSection(ExperienceReplayConfig.defaults()), 12);
        var recorded = new AtomicLong(0);
        strategy.setTokenRecorder(recorded::addAndGet);
    }
}
