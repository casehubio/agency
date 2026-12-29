package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.GateType;
import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ClauseResolution;
import io.casehub.platform.api.nlp.CompositionMode;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class ReflexInterceptorTest {

    @Test
    void highConfidence_returnsExecute() {
        var resolved = new IntentResolution.Resolved(
            new AtomicIntent("trigger-flash-crash", "fsitrading", Set.of()),
            new ConfidenceScore(0.98, ConfidenceScore.ConfidenceBand.AUTO_EXECUTE),
            Map.of(), 0
        );
        var toolMapping = new ToolMapping("trigger-flash-crash", "fsitrading",
            "casehub:step-file", Map.of("file", "playbooks/flash-crash-response.yaml"));
        var interceptor = new ReflexInterceptor(
            mockNormaliser(resolved), mockToolRegistry(toolMapping));

        var result = interceptor.intercept(context("handle the flash crash"));
        assertInstanceOf(InterceptResult.Execute.class, result);
        var execute = (InterceptResult.Execute) result;
        assertEquals("casehub:step-file", execute.call().toolName());
    }

    @Test
    void mediumConfidence_returnsGateConfirmation() {
        var resolved = new IntentResolution.Resolved(
            new AtomicIntent("trigger-flash-crash", "fsitrading", Set.of()),
            new ConfidenceScore(0.85, ConfidenceScore.ConfidenceBand.CONFIRM),
            Map.of(), 0
        );
        var interceptor = new ReflexInterceptor(
            mockNormaliser(resolved), mockToolRegistry(null));

        var result = interceptor.intercept(context("handle the flash crash"));
        assertInstanceOf(InterceptResult.Gate.class, result);
        assertEquals(GateType.CONFIRMATION, ((InterceptResult.Gate) result).type());
    }

    @Test
    void lowConfidence_returnsPassThrough() {
        var unresolved = new IntentResolution.Unresolved("gibberish");
        var interceptor = new ReflexInterceptor(
            mockNormaliser(unresolved), mockToolRegistry(null));

        var result = interceptor.intercept(context("gibberish"));
        assertInstanceOf(InterceptResult.PassThrough.class, result);
    }

    @Test
    void priorityIs100() {
        var interceptor = new ReflexInterceptor(
            mockNormaliser(new IntentResolution.Unresolved("")), mockToolRegistry(null));
        assertEquals(100, interceptor.priority());
    }

    @Test
    void ambiguousInFirstNamespace_resolvedInSecond_findsResolution() {
        var ambiguous = new IntentResolution.Ambiguous(
                List.of(new IntentResolution.Resolved(new AtomicIntent("halt-orders", "ns-a", Set.of()),
                                new ConfidenceScore(0.6, ConfidenceScore.ConfidenceBand.CONFIRM), Map.of(), 0),
                        new IntentResolution.Resolved(new AtomicIntent("cancel-orders", "ns-a", Set.of()),
                                new ConfidenceScore(0.55, ConfidenceScore.ConfidenceBand.CONFIRM), Map.of(), 0)));
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("halt-orders", "ns-b", Set.of()),
                new ConfidenceScore(0.98, ConfidenceScore.ConfidenceBand.AUTO_EXECUTE),
                Map.of(), 0);
        var toolMapping = new ToolMapping("halt-orders", "ns-b",
                                          "fsitrading:halt-orders", Map.of());

        IntentNormaliser normaliser = (text, ns) ->
                                              "ns-a".equals(ns) ? ambiguous : resolved;

        var interceptor = new ReflexInterceptor(normaliser, mockToolRegistry(toolMapping));
        var ctx         = new InterceptContext("halt orders", "trader-1", List.of("ns-a", "ns-b"), Map.of());
        var result      = interceptor.intercept(ctx);

        assertInstanceOf(InterceptResult.Execute.class, result);
    }

    @Test
    void composedInFirstNamespace_resolvedInSecond_findsResolution() {
        var composed = new IntentResolution.Composed(
                List.of(new ClauseResolution("halt orders",
                                new IntentResolution.Resolved(new AtomicIntent("halt-orders", "ns-a", Set.of()),
                                        new ConfidenceScore(0.9, ConfidenceScore.ConfidenceBand.AUTO_EXECUTE), Map.of(), 0)),
                        new ClauseResolution("show positions",
                                new IntentResolution.Resolved(new AtomicIntent("show-positions", "ns-a", Set.of()),
                                        new ConfidenceScore(0.9, ConfidenceScore.ConfidenceBand.AUTO_EXECUTE), Map.of(), 0))),
                CompositionMode.SEQUENTIAL);
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("halt-orders", "ns-b", Set.of()),
                new ConfidenceScore(0.98, ConfidenceScore.ConfidenceBand.AUTO_EXECUTE),
                Map.of(), 0);
        var toolMapping = new ToolMapping("halt-orders", "ns-b",
                                          "fsitrading:halt-orders", Map.of());

        IntentNormaliser normaliser = (text, ns) ->
                                              "ns-a".equals(ns) ? composed : resolved;

        var interceptor = new ReflexInterceptor(normaliser, mockToolRegistry(toolMapping));
        var ctx         = new InterceptContext("halt orders", "trader-1", List.of("ns-a", "ns-b"), Map.of());
        var result      = interceptor.intercept(ctx);

        assertInstanceOf(InterceptResult.Execute.class, result);
    }


    private static IntentNormaliser mockNormaliser(IntentResolution result) {
        return (text, namespace) -> result;
    }

    private static ToolMappingRegistry mockToolRegistry(ToolMapping mapping) {
        return new ToolMappingRegistry() {
            @Override public void register(ToolMapping m) {}
            @Override public Optional<ToolMapping> resolve(String intentName, String namespace) {
                return Optional.ofNullable(mapping);
            }
            @Override public Set<ToolMapping> allMappings(String namespace) { return Set.of(); }
        };
    }

    private static InterceptContext context(String text) {
        return new InterceptContext(text, "trader-1", List.of("fsitrading"), Map.of());
    }
}
