package io.casehub.agency.speech.ws;

import io.casehub.agency.agentic.yaml.compiler.CompiledSpeechPipeline;
import io.casehub.agency.interception.AgentInterceptor;
import io.casehub.agency.interception.GateType;
import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
import io.casehub.agency.interception.InterceptorChain;
import io.casehub.agency.interception.ToolCall;
import io.casehub.agency.speech.ws.protocol.AvatarMessage;
import io.casehub.connectors.voice.model.SynthesisResult;
import io.casehub.connectors.voice.model.TranscriptionResult;
import io.casehub.connectors.voice.spi.EndpointAction;
import io.casehub.connectors.voice.spi.EndpointDetectionPolicy;
import io.casehub.connectors.voice.spi.RecognitionStream;
import io.casehub.connectors.voice.spi.StreamingSpeechToText;
import io.casehub.connectors.voice.spi.TextToSpeech;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SpeechSessionInterceptionTest {

    private StreamingSpeechToText sttService;
    private TextToSpeech ttsService;
    private List<String> sentTextMessages;
    private List<byte[]> sentBinaryMessages;

    @BeforeEach
    void setUp() {
        sttService = mock(StreamingSpeechToText.class);
        ttsService = mock(TextToSpeech.class);
        when(ttsService.synthesise(any(), any())).thenReturn(
            new SynthesisResult(new byte[]{1, 2, 3}, "wav", List.of()));
        sentTextMessages = new CopyOnWriteArrayList<>();
        sentBinaryMessages = new CopyOnWriteArrayList<>();
    }

    private SpeechSession createSession() {
        return new SpeechSession(
            sttService, ttsService, CompiledSpeechPipeline.EMPTY,
            null, // no responseGenerator — TurnExecutor sends Error if LLM path reached
            new DefaultPromptAssembler(null),
            sentTextMessages::add,
            sentBinaryMessages::add);
    }

    private void awaitTurnComplete() {
        await().atMost(5, TimeUnit.SECONDS)
            .until(() -> sentTextMessages.stream()
                .anyMatch(s -> s.contains("\"type\":\"turnComplete\"")));
    }

    private void awaitTurnOrError() {
        await().atMost(5, TimeUnit.SECONDS)
            .until(() -> sentTextMessages.stream()
                .anyMatch(s -> s.contains("\"type\":\"turnComplete\"")
                    || s.contains("\"type\":\"error\"")));
    }

    @Test
    void executeResult_shortCircuitsLlm() {
        var chain = InterceptorChain.of(List.of(interceptor(100,
            ctx -> new InterceptResult.Execute(
                new ToolCall("casehub:step-file", Map.of("file", "flash-crash.yaml")),
                Map.of()))));

        var session = createSession()
            .withInterceptorChain(chain)
            .withNamespaces(List.of("fsitrading"));

        session.handleText("handle the flash crash");
        awaitTurnComplete();

        assertThat(sentTextMessages).anySatisfy(json ->
            assertThat(json).contains("\"type\":\"transcript\""));
        assertThat(sentTextMessages).anySatisfy(json ->
            assertThat(json).contains("\"type\":\"turnComplete\""));
        // No LLM error — proves TurnExecutor's LLM path was not reached
        assertThat(sentTextMessages).noneSatisfy(json ->
            assertThat(json).contains("No LLM provider configured"));
        // Proactive speech was synthesized
        assertThat(sentBinaryMessages).isNotEmpty();

        session.close();
    }

    @Test
    void gateResult_triggersConfirmationPrompt() {
        var chain = InterceptorChain.of(List.of(interceptor(100,
            ctx -> new InterceptResult.Gate(
                GateType.CONFIRMATION, "Confirm intent: halt-orders", Map.of()))));

        var session = createSession()
            .withInterceptorChain(chain)
            .withNamespaces(List.of("fsitrading"));

        session.handleText("halt all orders");
        awaitTurnComplete();

        assertThat(sentTextMessages).noneSatisfy(json ->
            assertThat(json).contains("No LLM provider configured"));
        assertThat(sentBinaryMessages).isNotEmpty();

        session.close();
    }

    @Test
    void passThroughResult_delegatesToTurnExecutor() {
        var chain = InterceptorChain.of(List.of(interceptor(100,
            ctx -> new InterceptResult.PassThrough())));

        var session = createSession()
            .withInterceptorChain(chain)
            .withNamespaces(List.of("fsitrading"));

        session.handleText("hello");
        awaitTurnOrError();

        // With no responseGenerator, TurnExecutor sends error — proves it was called
        assertThat(sentTextMessages).anySatisfy(json ->
            assertThat(json).contains("No LLM provider configured"));

        session.close();
    }

    @Test
    void absentChain_backwardCompatible() {
        var session = createSession(); // no interceptor chain

        session.handleText("hello");
        awaitTurnOrError();

        // With no responseGenerator, TurnExecutor sends error — proves direct delegation
        assertThat(sentTextMessages).anySatisfy(json ->
            assertThat(json).contains("No LLM provider configured"));

        session.close();
    }

    @Test
    void rejectResult_synthesizesDenial() {
        var chain = InterceptorChain.of(List.of(interceptor(100,
            ctx -> new InterceptResult.Reject("Action prohibited by policy", Map.of()))));

        var session = createSession()
            .withInterceptorChain(chain)
            .withNamespaces(List.of("fsitrading"));

        session.handleText("close all positions");
        awaitTurnComplete();

        assertThat(sentTextMessages).noneSatisfy(json ->
            assertThat(json).contains("No LLM provider configured"));
        assertThat(sentBinaryMessages).isNotEmpty();

        session.close();
    }

    @Test
    void endpointDetection_evaluatesInterceptorChain() {
        var stream    = mock(RecognitionStream.class);
        var callCount = new AtomicInteger(0);
        when(stream.partialResult()).thenAnswer(inv -> callCount.incrementAndGet() <= 2 ? "halt all orders" : "");
        when(stream.segmentResult()).thenReturn(new TranscriptionResult("halt all orders.", "en", 0.95));

        when(sttService.startStream(any())).thenReturn(stream);

        EndpointDetectionPolicy endpointPolicy = (s, partial) ->
                                                         partial != null && partial.contains("halt") ? EndpointAction.ENDPOINT_DETECTED : EndpointAction.CONTINUE;

        var chain = InterceptorChain.of(List.of(interceptor(100,
                                                            ctx -> new InterceptResult.Gate(
                                                                    GateType.CONFIRMATION, "Confirm intent: halt-orders", Map.of()))));

        var session = createSession()
                              .withInterceptorChain(chain)
                              .withNamespaces(List.of("fsitrading"))
                              .withEndpointPolicy(endpointPolicy);

        session.handleStart(new AvatarMessage.Start(16000));

        await().atMost(5, TimeUnit.SECONDS)
               .until(() -> sentBinaryMessages.size() > 0
                            || sentTextMessages.stream().anyMatch(s -> s.contains("\"type\":\"turnComplete\"")));

        assertThat(sentTextMessages).noneSatisfy(json ->
                                                         assertThat(json).contains("No LLM provider configured"));
        assertThat(sentBinaryMessages).isNotEmpty();

        session.close();
    }

    @Test
    void executeResult_dispatchesToolCall() {
        var dispatched = new CopyOnWriteArrayList<ToolCall>();
        var chain = InterceptorChain.of(List.of(interceptor(100,
                                                            ctx -> new InterceptResult.Execute(
                                                                    new ToolCall("casehub:step-file", Map.of("file", "playbooks/flash-crash.yaml")),
                                                                    Map.of()))));

        var session = createSession()
                              .withInterceptorChain(chain)
                              .withNamespaces(List.of("fsitrading"))
                              .withToolDispatcher(dispatched::add);

        session.handleText("handle the flash crash");
        awaitTurnComplete();

        assertThat(dispatched).hasSize(1);
        assertThat(dispatched.get(0).toolName()).isEqualTo("casehub:step-file");
        assertThat(dispatched.get(0).arguments()).containsEntry("file", "playbooks/flash-crash.yaml");

        session.close();
    }

    @Test
    void executeResult_withoutDispatcher_narrationOnly() {
        var chain = InterceptorChain.of(List.of(interceptor(100,
                                                            ctx -> new InterceptResult.Execute(
                                                                    new ToolCall("casehub:step-file", Map.of("file", "playbooks/flash-crash.yaml")),
                                                                    Map.of()))));

        var session = createSession()
                              .withInterceptorChain(chain)
                              .withNamespaces(List.of("fsitrading"));

        session.handleText("handle the flash crash");
        awaitTurnComplete();

        assertThat(sentBinaryMessages).isNotEmpty();
        assertThat(sentTextMessages).noneSatisfy(json ->
                                                         assertThat(json).contains("No LLM provider configured"));

        session.close();
    }


    private static AgentInterceptor interceptor(int priority,
            java.util.function.Function<InterceptContext, InterceptResult> action) {
        return new AgentInterceptor() {
            @Override public InterceptResult intercept(InterceptContext ctx) { return action.apply(ctx); }
            @Override public int priority() { return priority; }
        };
    }
}
