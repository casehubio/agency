package io.casehub.engine.agentic.judgment;

import io.casehub.api.model.JudgmentTarget;
import io.casehub.engine.common.internal.event.JudgmentCompletedEvent;
import io.casehub.engine.common.spi.JudgmentPayload;
import io.casehub.engine.common.spi.JudgmentRequest;
import io.casehub.platform.agent.AgentProvider;
import io.smallrye.mutiny.Multi;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmJudgmentSchedulerTest {

    @Test
    void publishesCompletionEventWhenLlmFails() throws InterruptedException {
        var provider = mock(AgentProvider.class);
        when(provider.invoke(any()))
                .thenReturn(Multi.createFrom().failure(new RuntimeException("API unavailable")));

        var published = new ArrayList<JudgmentCompletedEvent>();
        var latch     = new CountDownLatch(1);

        var scheduler = new LlmJudgmentScheduler(
                Optional.of(provider),
                event -> {
                    published.add(event);
                    latch.countDown();
                });

        var target = mock(JudgmentTarget.class);
        when(target.prompt()).thenReturn("Review this");
        when(target.evidenceRequirements()).thenReturn(List.of());

        var payload = mock(JudgmentPayload.BindingPayload.class);
        when(payload.target()).thenReturn(target);
        when(payload.inputData()).thenReturn(Map.of());

        var caseId = UUID.randomUUID();
        var request = new JudgmentRequest(caseId, "tenant-1", "binding-1", payload);

        scheduler.schedule(request);
        boolean completed = latch.await(5, TimeUnit.SECONDS);

        assertThat(completed).as("completion event should be published within timeout").isTrue();
        assertThat(published).hasSize(1);
        assertThat(published.get(0).caseId()).isEqualTo(caseId);
        assertThat(published.get(0).bindingName()).isEqualTo("binding-1");
    }
}
