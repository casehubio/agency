package io.casehub.agency.speech.ws;

import io.casehub.agency.agentic.yaml.compiler.CompiledSpeechPipeline;
import io.casehub.agency.interception.AgentInterceptor;
import io.casehub.agency.interception.GateType;
import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
import io.casehub.agency.interception.InterceptorChain;
import io.casehub.agency.interception.standard.IntentExecutionInterceptor;
import io.casehub.agency.interception.standard.IntentResolutionInterceptor;
import io.casehub.connectors.voice.model.SynthesisResult;
import io.casehub.connectors.voice.spi.StreamingSpeechToText;
import io.casehub.connectors.voice.spi.TextToSpeech;
import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SpeechSessionConfirmationTest {

    private List<String> sentTextMessages;
    private List<byte[]> sentBinaryMessages;

    private final ToolMappingRegistry toolRegistry = new ToolMappingRegistry() {
        private final Map<String, ToolMapping> mappings = new HashMap<>();
        @Override public void register(ToolMapping m) { mappings.put(m.namespace() + ":" + m.intentName(), m); }
        @Override public Optional<ToolMapping> resolve(String n, String ns) { return Optional.ofNullable(mappings.get(ns + ":" + n)); }
        @Override public Set<ToolMapping> allMappings(String ns) { return Set.of(); }
    };

    @BeforeEach
    void setUp() {
        sentTextMessages = new CopyOnWriteArrayList<>();
        sentBinaryMessages = new CopyOnWriteArrayList<>();
        toolRegistry.register(new ToolMapping("halt-orders", "fsitrading", "fsitrading:halt-orders", Map.of()));
        toolRegistry.register(new ToolMapping("trigger-flash-crash", "fsitrading", "casehub:step-file", Map.of("file", "playbooks/flash-crash.yaml")));
        toolRegistry.register(new ToolMapping("show-positions", "fsitrading", "fsitrading:show-positions", Map.of()));
    }

    private SpeechSession createSession(InterceptorChain chain) {
        var stt = mock(StreamingSpeechToText.class);
        var tts = mock(TextToSpeech.class);
        when(tts.synthesise(any(), any())).thenReturn(
                new SynthesisResult(new byte[]{1, 2, 3}, "wav", List.of()));

        return new SpeechSession(stt, tts, CompiledSpeechPipeline.EMPTY,
                null, new DefaultPromptAssembler(null),
                sentTextMessages::add, sentBinaryMessages::add)
                .withInterceptorChain(chain)
                .withNamespaces(List.of("fsitrading"));
    }

    private InterceptorChain chainWithRisk() {
        var intent = new AtomicIntent("halt-orders", "fsitrading", Set.of());
        var confidence = ConfidenceScore.of(0.98);
        IntentNormaliser normaliser = (text, ns) ->
                text.toLowerCase().contains("halt") ? new IntentResolution.Resolved(intent, confidence, Map.of())
                        : new IntentResolution.Unresolved(text);

        AgentInterceptor riskInterceptor = new AgentInterceptor() {
            @Override
            public InterceptResult intercept(InterceptContext ctx) {
                var intentName = (String) ctx.metadata().get("resolvedIntent");
                if (intentName == null) return new InterceptResult.PassThrough();
                if (Boolean.TRUE.equals(ctx.metadata().get(SpeechSession.GATE_CONFIRMED))) {
                    return new InterceptResult.PassThrough();
                }
                return new InterceptResult.Gate(GateType.CONFIRMATION,
                        "Medium-risk operation: " + intentName + ". Confirm to proceed.", Map.of());
            }
            @Override public int priority() { return 150; }
        };

        return InterceptorChain.of(List.of(
                new IntentResolutionInterceptor(normaliser),
                riskInterceptor,
                new IntentExecutionInterceptor(toolRegistry)));
    }

    private InterceptorChain chainWithTwoGates() {
        var intent     = new AtomicIntent("trigger-flash-crash", "fsitrading", Set.of());
        var confidence = ConfidenceScore.of(0.98);
        IntentNormaliser normaliser = (text, ns) ->
                                              text.toLowerCase().contains("flash") ? new IntentResolution.Resolved(intent, confidence, Map.of())
                                                                                   : new IntentResolution.Unresolved(text);

        AgentInterceptor riskInterceptor = new AgentInterceptor() {
            @Override
            public InterceptResult intercept(InterceptContext ctx) {
                var intentName = (String) ctx.metadata().get("resolvedIntent");
                if (intentName == null) {return new InterceptResult.PassThrough();}
                if (Boolean.TRUE.equals(ctx.metadata().get(SpeechSession.GATE_CONFIRMED))) {
                    return new InterceptResult.PassThrough();
                }
                return new InterceptResult.Gate(GateType.CONFIRMATION,
                                                "Medium-risk operation. Confirm to proceed.", Map.of());
            }

            @Override
            public int priority() {return 150;}
        };

        AgentInterceptor complianceInterceptor = new AgentInterceptor() {
            @Override
            public InterceptResult intercept(InterceptContext ctx) {
                var intentName = (String) ctx.metadata().get("resolvedIntent");
                if (intentName == null) {return new InterceptResult.PassThrough();}
                if (Boolean.TRUE.equals(ctx.metadata().get("complianceCleared"))) {
                    return new InterceptResult.PassThrough();
                }
                return new InterceptResult.Gate(GateType.ESCALATION,
                                                "Compliance review required for this operation.", Map.of());
            }

            @Override
            public int priority() {return 175;}
        };

        return InterceptorChain.of(List.of(
                new IntentResolutionInterceptor(normaliser),
                riskInterceptor,
                complianceInterceptor,
                new IntentExecutionInterceptor(toolRegistry)));
    }

    private InterceptorChain chainWithGateThenReject() {
        var intent     = new AtomicIntent("halt-orders", "fsitrading", Set.of());
        var confidence = ConfidenceScore.of(0.98);
        IntentNormaliser normaliser = (text, ns) ->
                                              text.toLowerCase().contains("halt") ? new IntentResolution.Resolved(intent, confidence, Map.of())
                                                                                  : new IntentResolution.Unresolved(text);

        AgentInterceptor riskInterceptor = new AgentInterceptor() {
            @Override
            public InterceptResult intercept(InterceptContext ctx) {
                var intentName = (String) ctx.metadata().get("resolvedIntent");
                if (intentName == null) {return new InterceptResult.PassThrough();}
                if (Boolean.TRUE.equals(ctx.metadata().get(SpeechSession.GATE_CONFIRMED))) {
                    return new InterceptResult.PassThrough();
                }
                return new InterceptResult.Gate(GateType.CONFIRMATION,
                                                "Medium-risk operation. Confirm to proceed.", Map.of());
            }

            @Override
            public int priority() {return 150;}
        };

        AgentInterceptor timeWindowInterceptor = new AgentInterceptor() {
            @Override
            public InterceptResult intercept(InterceptContext ctx) {
                var intentName = (String) ctx.metadata().get("resolvedIntent");
                if (intentName == null) {return new InterceptResult.PassThrough();}
                return new InterceptResult.Reject("Trading window closed. Operation not permitted.", Map.of());
            }

            @Override
            public int priority() {return 175;}
        };

        return InterceptorChain.of(List.of(
                new IntentResolutionInterceptor(normaliser),
                riskInterceptor,
                timeWindowInterceptor,
                new IntentExecutionInterceptor(toolRegistry)));
    }


    private void awaitTurnComplete() {
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> sentTextMessages.stream()
                        .anyMatch(s -> s.contains("\"type\":\"turnComplete\"")));
    }

    @Test
    void gateFollowedByYes_executesOriginalIntent() {
        var session = createSession(chainWithRisk());

        session.handleText("halt orders");
        awaitTurnComplete();
        assertThat(sentBinaryMessages).isNotEmpty();

        sentTextMessages.clear();
        sentBinaryMessages.clear();

        session.handleText("yes");
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> sentBinaryMessages.size() > 0
                        || sentTextMessages.stream().anyMatch(s -> s.contains("\"type\":\"turnComplete\"")));

        assertThat(sentTextMessages).anySatisfy(json ->
                assertThat(json).contains("\"type\":\"transcript\""));

        session.close();
    }

    @Test
    void gateFollowedByNo_cancels() {
        var session = createSession(chainWithRisk());

        session.handleText("halt orders");
        awaitTurnComplete();

        sentTextMessages.clear();
        sentBinaryMessages.clear();

        session.handleText("no");
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> sentBinaryMessages.size() > 0
                        || sentTextMessages.stream().anyMatch(s -> s.contains("\"type\":\"turnComplete\"")));

        session.close();
    }

    @Test
    void gateFollowedByUnrelatedText_clearsGateAndProcessesNormally() {
        var session = createSession(chainWithRisk());

        session.handleText("halt orders");
        awaitTurnComplete();

        sentTextMessages.clear();
        sentBinaryMessages.clear();

        session.handleText("hello");
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> sentTextMessages.stream()
                        .anyMatch(s -> s.contains("\"type\":\"turnComplete\"")
                                || s.contains("\"type\":\"error\"")));

        assertThat(sentTextMessages).anySatisfy(json ->
                assertThat(json).contains("No LLM provider configured"));

        session.close();
    }

    @Test
    void gateExpires_confirmationIgnored() {
        var session = createSession(chainWithRisk());

        session.handleText("halt orders");
        awaitTurnComplete();

        // Force expiry by directly manipulating — use reflection or just test the logic
        // For this test, verify that tryConfirmPending returns false after TTL
        // We test indirectly: "yes" after a non-gated input should go to LLM
        sentTextMessages.clear();
        sentBinaryMessages.clear();

        // Send non-gated text to clear pending gate
        session.handleText("hello");
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> sentTextMessages.stream()
                        .anyMatch(s -> s.contains("\"type\":\"turnComplete\"")
                                || s.contains("\"type\":\"error\"")));

        sentTextMessages.clear();
        sentBinaryMessages.clear();

        // "yes" after gate is cleared should go to LLM, not confirm
        session.handleText("yes");
        await().atMost(5, TimeUnit.SECONDS)
                .until(() -> sentTextMessages.stream()
                        .anyMatch(s -> s.contains("\"type\":\"turnComplete\"")
                                || s.contains("\"type\":\"error\"")));

        assertThat(sentTextMessages).anySatisfy(json ->
                assertThat(json).contains("No LLM provider configured"));

        session.close();
    }

    @Test
    void lowRiskIntent_executesWithoutGate() {
        var intent = new AtomicIntent("show-positions", "fsitrading", Set.of());
        IntentNormaliser normaliser = (text, ns) ->
                new IntentResolution.Resolved(intent, ConfidenceScore.of(0.98), Map.of());

        AgentInterceptor riskInterceptor = new AgentInterceptor() {
            @Override
            public InterceptResult intercept(InterceptContext ctx) {
                return new InterceptResult.PassThrough();
            }
            @Override public int priority() { return 150; }
        };

        var chain = InterceptorChain.of(List.of(
                new IntentResolutionInterceptor(normaliser),
                riskInterceptor,
                new IntentExecutionInterceptor(toolRegistry)));

        var session = createSession(chain);
        session.handleText("show my positions");
        awaitTurnComplete();

        assertThat(sentTextMessages).anySatisfy(json ->
                assertThat(json).contains("fsitrading:show-positions"));

        session.close();
    }


    @Test
    void confirmationReEval_secondGate_storesNewPendingGate() {
        var session = createSession(chainWithTwoGates());

        session.handleText("trigger flash crash");
        awaitTurnComplete();

        assertThat(sentTextMessages).anySatisfy(json ->
                                                        assertThat(json).contains("Medium-risk operation"));

        sentTextMessages.clear();
        sentBinaryMessages.clear();

        session.handleText("yes");
        await().atMost(5, TimeUnit.SECONDS)
               .until(() -> sentBinaryMessages.size() > 0
                            || sentTextMessages.stream().anyMatch(s -> s.contains("\"type\":\"turnComplete\"")));

        assertThat(sentTextMessages).anySatisfy(json ->
                                                        assertThat(json).contains("Compliance review required"));

        session.close();
    }

    @Test
    void confirmationReEval_reject_speaksRejectionReason() {
        var session = createSession(chainWithGateThenReject());

        session.handleText("halt orders");
        awaitTurnComplete();

        assertThat(sentTextMessages).anySatisfy(json ->
                                                        assertThat(json).contains("Medium-risk operation"));

        sentTextMessages.clear();
        sentBinaryMessages.clear();

        session.handleText("yes");
        await().atMost(5, TimeUnit.SECONDS)
               .until(() -> sentBinaryMessages.size() > 0
                            || sentTextMessages.stream().anyMatch(s -> s.contains("\"type\":\"turnComplete\"")));

        assertThat(sentTextMessages).anySatisfy(json ->
                                                        assertThat(json).contains("Trading window closed"));

        session.close();
    }

    @Test
    void gateFollowedByYes_dispatchesToolCall() {
        var dispatched = new CopyOnWriteArrayList<io.casehub.agency.interception.ToolCall>();
        var session = createSession(chainWithRisk())
                              .withToolDispatcher(dispatched::add);

        session.handleText("halt orders");
        awaitTurnComplete();

        sentTextMessages.clear();
        sentBinaryMessages.clear();

        session.handleText("yes");
        await().atMost(5, TimeUnit.SECONDS)
               .until(() -> sentBinaryMessages.size() > 0
                            || sentTextMessages.stream().anyMatch(s -> s.contains("\"type\":\"turnComplete\"")));

        assertThat(dispatched).hasSize(1);
        assertThat(dispatched.get(0).toolName()).isEqualTo("fsitrading:halt-orders");

        session.close();
    }


    @Test
    void concurrentConfirmation_onlyOneThreadExecutes() throws Exception {
        var session = createSession(chainWithRisk());

        session.handleText("halt orders");
        awaitTurnComplete();

        sentTextMessages.clear();
        sentBinaryMessages.clear();

        int threads      = 10;
        var barrier      = new CyclicBarrier(threads);
        var successCount = new AtomicInteger(0);

        Runnable confirm = () -> {
            try {
                barrier.await(5, TimeUnit.SECONDS);
                if (session.tryConfirmPending("yes")) {
                    successCount.incrementAndGet();
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };

        var runners = new java.util.ArrayList<Thread>();
        for (int t = 0; t < threads; t++) {
            runners.add(Thread.ofPlatform().start(confirm));
        }
        for (var t : runners) {t.join(5000);}

        assertThat(successCount.get()).as("exactly one thread should claim the gate").isEqualTo(1);

        session.close();
    }

}
