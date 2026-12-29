package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.AgentInterceptor;
import io.casehub.agency.interception.GateType;
import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
import io.casehub.agency.interception.InterceptorChain;
import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ClauseResolution;
import io.casehub.platform.api.nlp.CompositionMode;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SplitReflexChainCompositionTest {

    private final Map<String, ToolMapping> toolMappings = new HashMap<>();

    private final ToolMappingRegistry toolRegistry = new ToolMappingRegistry() {
        @Override public void register(ToolMapping m) { toolMappings.put(m.namespace() + ":" + m.intentName(), m); }
        @Override public Optional<ToolMapping> resolve(String n, String ns) { return Optional.ofNullable(toolMappings.get(ns + ":" + n)); }
        @Override public Set<ToolMapping> allMappings(String ns) { return Set.of(); }
    };

    @BeforeEach
    void setUp() {
        toolRegistry.register(new ToolMapping("show-positions", "trading", "fsitrading:show-positions", Map.of()));
        toolRegistry.register(new ToolMapping("halt-orders", "trading", "fsitrading:halt-orders", Map.of()));
        toolRegistry.register(new ToolMapping("trigger-flash-crash", "trading", "casehub:step-file", Map.of("file", "playbooks/flash-crash.yaml")));
    }

    private InterceptorChain chainWithRisk(IntentNormaliser normaliser, AgentInterceptor riskInterceptor) {
        return InterceptorChain.of(List.of(
                new IntentResolutionInterceptor(normaliser),
                riskInterceptor,
                new IntentExecutionInterceptor(toolRegistry)
        ));
    }

    private IntentNormaliser resolving(String intentName, double score) {
        var intent = new AtomicIntent(intentName, "trading", Set.of());
        var confidence = ConfidenceScore.of(score);
        return (text, ns) -> new IntentResolution.Resolved(intent, confidence, Map.of());
    }

    private static AgentInterceptor riskInterceptor(java.util.function.BiFunction<String, InterceptContext, String> evaluator) {
        return new AgentInterceptor() {
            @Override
            public InterceptResult intercept(InterceptContext ctx) {
                var intentName = (String) ctx.metadata().get(IntentResolutionInterceptor.RESOLVED_INTENT);
                if (intentName == null) return new InterceptResult.PassThrough();
                return switch (evaluator.apply(intentName, ctx)) {
                    case "HIGH" -> new InterceptResult.Gate(GateType.DUAL_APPROVAL, "High risk: " + intentName, Map.of());
                    case "MEDIUM" -> new InterceptResult.Gate(GateType.CONFIRMATION, "Medium risk: " + intentName, Map.of());
                    default -> new InterceptResult.PassThrough();
                };
            }

            @Override
            public int priority() { return 150; }
        };
    }

    @Test
    void lowRiskAutoExecute_executesDirectly() {
        var chain = chainWithRisk(resolving("show-positions", 0.98), riskInterceptor((n, c) -> "LOW"));
        var ctx = new InterceptContext("show my positions", "trader-1", List.of("trading"), new HashMap<>());

        var result = chain.evaluate(ctx);
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
        assertEquals("fsitrading:show-positions", ((InterceptResult.Execute) result.terminal()).call().toolName());
    }

    @Test
    void mediumRiskAutoExecute_riskOverridesConfidence() {
        var chain = chainWithRisk(resolving("halt-orders", 0.98), riskInterceptor((n, c) -> "MEDIUM"));
        var ctx = new InterceptContext("halt orders", "trader-1", List.of("trading"), new HashMap<>());

        var result = chain.evaluate(ctx);
        assertInstanceOf(InterceptResult.Gate.class, result.terminal());
        assertEquals(GateType.CONFIRMATION, ((InterceptResult.Gate) result.terminal()).type());
        assertTrue(((InterceptResult.Gate) result.terminal()).reason().contains("Medium risk"));
    }

    @Test
    void highRisk_requiresDualApproval() {
        var chain = chainWithRisk(resolving("trigger-flash-crash", 0.99), riskInterceptor((n, c) -> "HIGH"));
        var ctx = new InterceptContext("run flash crash playbook", "trader-1", List.of("trading"), new HashMap<>());

        var result = chain.evaluate(ctx);
        assertInstanceOf(InterceptResult.Gate.class, result.terminal());
        assertEquals(GateType.DUAL_APPROVAL, ((InterceptResult.Gate) result.terminal()).type());
    }

    @Test
    void unresolvedIntent_passesThrough() {
        IntentNormaliser noMatch = (text, ns) -> new IntentResolution.Unresolved(text);
        var chain = chainWithRisk(noMatch, riskInterceptor((n, c) -> "HIGH"));
        var ctx = new InterceptContext("what is the weather", "trader-1", List.of("trading"), new HashMap<>());

        var result = chain.evaluate(ctx);
        assertNull(result.terminal());
    }

    @Test
    void noRiskInterceptor_behavesLikeOriginalReflex() {
        var chain = InterceptorChain.of(List.of(
                new IntentResolutionInterceptor(resolving("show-positions", 0.98)),
                new IntentExecutionInterceptor(toolRegistry)
        ));
        var ctx = new InterceptContext("show positions", "trader-1", List.of("trading"), new HashMap<>());

        var result = chain.evaluate(ctx);
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
    }

    @Test
    void confirmBandWithLowRisk_gatesOnConfidence() {
        var chain = chainWithRisk(resolving("halt-orders", 0.90), riskInterceptor((n, c) -> "LOW"));
        var ctx = new InterceptContext("halt orders", "trader-1", List.of("trading"), new HashMap<>());

        var result = chain.evaluate(ctx);
        assertInstanceOf(InterceptResult.Gate.class, result.terminal());
        assertTrue(((InterceptResult.Gate) result.terminal()).reason().contains("Confirm intent"));
    }

    @Test
    void ambiguousInFirstNamespace_resolvedInSecond_findsResolution() {
        var ambiguous = new IntentResolution.Ambiguous(
                List.of(new IntentResolution.Resolved(new AtomicIntent("halt-orders", "ns-a", Set.of()),
                                ConfidenceScore.of(0.6), Map.of()),
                        new IntentResolution.Resolved(new AtomicIntent("cancel-orders", "ns-a", Set.of()),
                                ConfidenceScore.of(0.55), Map.of())));
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("show-positions", "trading", Set.of()),
                ConfidenceScore.of(0.98), Map.of());

        IntentNormaliser normaliser = (text, ns) ->
                                              "ns-a".equals(ns) ? ambiguous : resolved;

        var chain = chainWithRisk(normaliser, riskInterceptor((n, c) -> "LOW"));
        var ctx   = new InterceptContext("show positions", "trader-1", List.of("ns-a", "trading"), new HashMap<>());

        var result = chain.evaluate(ctx);
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
    }

    @Test
    void composedInFirstNamespace_resolvedInSecond_findsResolution() {
        var composed = new IntentResolution.Composed(
                List.of(new ClauseResolution("halt orders",
                                new IntentResolution.Resolved(new AtomicIntent("halt-orders", "ns-a", Set.of()),
                                        ConfidenceScore.of(0.9), Map.of())),
                        new ClauseResolution("show positions",
                                new IntentResolution.Resolved(new AtomicIntent("show-positions", "ns-a", Set.of()),
                                        ConfidenceScore.of(0.9), Map.of()))),
                CompositionMode.SEQUENTIAL);
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("show-positions", "trading", Set.of()),
                ConfidenceScore.of(0.98), Map.of());

        IntentNormaliser normaliser = (text, ns) ->
                                              "ns-a".equals(ns) ? composed : resolved;

        var chain = chainWithRisk(normaliser, riskInterceptor((n, c) -> "LOW"));
        var ctx   = new InterceptContext("show positions", "trader-1", List.of("ns-a", "trading"), new HashMap<>());

        var result = chain.evaluate(ctx);
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
    }

}
