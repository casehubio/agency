package io.casehub.agency.speech.ws;

import io.casehub.agency.agentic.yaml.compiler.CompiledSpeechPipeline;
import io.casehub.agency.speech.briefing.ActionPrompt;
import io.casehub.agency.speech.briefing.BriefingContent;
import io.casehub.agency.speech.briefing.BriefingPriority;
import io.casehub.connectors.voice.model.SynthesisResult;
import io.casehub.connectors.voice.spi.StreamingSpeechToText;
import io.casehub.connectors.voice.spi.TextToSpeech;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VoiceBriefingDeliveryTest {

    private TextToSpeech ttsService;
    private List<String> sentTextMessages;
    private List<byte[]> sentBinaryMessages;

    @BeforeEach
    void setUp() {
        ttsService = mock(TextToSpeech.class);
        when(ttsService.synthesise(any(), any())).thenReturn(
            new SynthesisResult(new byte[]{1, 2, 3}, "wav", List.of()));
        sentTextMessages = new CopyOnWriteArrayList<>();
        sentBinaryMessages = new CopyOnWriteArrayList<>();
    }

    private SpeechSession createSession() {
        return new SpeechSession(
            mock(StreamingSpeechToText.class), ttsService, CompiledSpeechPipeline.EMPTY,
            null, null,
            new DefaultPromptAssembler(null),
            sentTextMessages::add,
            sentBinaryMessages::add,
            Map.of(), null, null, null);
    }

    private void awaitTurnComplete() {
        await().atMost(5, TimeUnit.SECONDS)
            .until(() -> sentTextMessages.stream()
                .anyMatch(s -> s.contains("\"type\":\"turnComplete\"")));
    }

    @Test
    void interruptBriefing_deliversImmediately() {
        var session = createSession();

        session.deliverBriefing(new BriefingContent(
            "Flash crash detected on AAPL. Down 7% in 90 seconds.",
            BriefingPriority.INTERRUPT,
            Optional.empty()));
        awaitTurnComplete();

        assertThat(sentTextMessages).anySatisfy(json ->
            assertThat(json).contains("\"type\":\"turnComplete\""));
        assertThat(sentBinaryMessages).isNotEmpty();

        session.close();
    }

    @Test
    void queueBriefing_deliversWhenIdle() {
        var session = createSession();

        session.deliverBriefing(new BriefingContent(
            "Risk level is elevated.",
            BriefingPriority.QUEUE,
            Optional.empty()));
        awaitTurnComplete();

        assertThat(sentBinaryMessages).isNotEmpty();

        session.close();
    }

    @Test
    void actionPromptCallbackInvoked() {
        var actionPrompts = new CopyOnWriteArrayList<ActionPrompt>();
        var prompt = new ActionPrompt(
            "Shall I run the flash crash playbook?",
            "confirm-flash-crash",
            Map.of("file", "flash-crash-response.yaml"),
            Duration.ofSeconds(60));

        var session = createSession()
            .withOnActionPrompt(actionPrompts::add);

        session.deliverBriefing(new BriefingContent(
            "Flash crash detected on AAPL.",
            BriefingPriority.INTERRUPT,
            Optional.of(prompt)));
        awaitTurnComplete();

        assertThat(actionPrompts).hasSize(1);
        assertThat(actionPrompts.get(0).confirmIntentName()).isEqualTo("confirm-flash-crash");
        assertThat(actionPrompts.get(0).ttl()).isEqualTo(Duration.ofSeconds(60));

        session.close();
    }

    @Test
    void briefingWithoutActionPrompt_noCallbackInvoked() {
        var actionPrompts = new CopyOnWriteArrayList<ActionPrompt>();

        var session = createSession()
            .withOnActionPrompt(actionPrompts::add);

        session.deliverBriefing(new BriefingContent(
            "Market volatility is high.",
            BriefingPriority.QUEUE,
            Optional.empty()));
        awaitTurnComplete();

        assertThat(actionPrompts).isEmpty();

        session.close();
    }


}
