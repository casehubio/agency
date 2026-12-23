package io.casehub.agency.orchestration.swarm;

import dev.langchain4j.model.chat.ChatModel;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.Mockito.mock;

class SwarmProvisioningAdvisorImplTokenRecorderTest {

    @Test
    void setTokenRecorder_accepts_null() {
        var advisor = new SwarmProvisioningAdvisorImpl(
                mock(ChatModel.class), new SwarmContext());
        advisor.setTokenRecorder(null);
    }

    @Test
    void setTokenRecorder_accepts_consumer() {
        var advisor = new SwarmProvisioningAdvisorImpl(
                mock(ChatModel.class), new SwarmContext());
        var recorded = new AtomicLong(0);
        advisor.setTokenRecorder(recorded::addAndGet);
    }
}
