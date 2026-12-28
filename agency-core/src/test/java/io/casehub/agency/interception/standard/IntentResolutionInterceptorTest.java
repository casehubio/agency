package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
import io.casehub.platform.api.nlp.*;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.casehub.agency.interception.standard.IntentResolutionInterceptor.*;
import static org.junit.jupiter.api.Assertions.*;

class IntentResolutionInterceptorTest {

    @Test
    void resolvedIntentEnrichesMetadata() {
        var intent = new AtomicIntent("show-positions", "trading", Set.of());
        var confidence = ConfidenceScore.of(0.98);
        IntentNormaliser normaliser = (text, ns) -> new IntentResolution.Resolved(intent, confidence, Map.of());

        var interceptor = new IntentResolutionInterceptor(normaliser);
        var metadata = new HashMap<String, Object>();
        var ctx = new InterceptContext("show my positions", "user-1", List.of("trading"), metadata);

        var result = interceptor.intercept(ctx);

        assertInstanceOf(InterceptResult.PassThrough.class, result);
        assertEquals("show-positions", metadata.get(RESOLVED_INTENT));
        assertEquals("trading", metadata.get(RESOLVED_NAMESPACE));
        assertEquals("AUTO_EXECUTE", metadata.get(CONFIDENCE_BAND));
        assertEquals(0.98, (double) metadata.get(CONFIDENCE_SCORE), 0.001);
    }

    @Test
    void unresolvedIntentLeavesMetadataEmpty() {
        IntentNormaliser normaliser = (text, ns) -> new IntentResolution.Unresolved(text);

        var interceptor = new IntentResolutionInterceptor(normaliser);
        var metadata = new HashMap<String, Object>();
        var ctx = new InterceptContext("what is the weather", "user-1", List.of("trading"), metadata);

        var result = interceptor.intercept(ctx);

        assertInstanceOf(InterceptResult.PassThrough.class, result);
        assertNull(metadata.get(RESOLVED_INTENT));
    }

    @Test
    void alwaysReturnsPassThrough() {
        var intent = new AtomicIntent("halt-orders", "trading", Set.of());
        var confidence = ConfidenceScore.of(0.99);
        IntentNormaliser normaliser = (text, ns) -> new IntentResolution.Resolved(intent, confidence, Map.of());

        var interceptor = new IntentResolutionInterceptor(normaliser);
        var ctx = new InterceptContext("halt orders", "user-1", List.of("trading"), new HashMap<>());

        assertInstanceOf(InterceptResult.PassThrough.class, interceptor.intercept(ctx));
    }

    @Test
    void priorityIs100() {
        IntentNormaliser normaliser = (text, ns) -> new IntentResolution.Unresolved(text);
        assertEquals(100, new IntentResolutionInterceptor(normaliser).priority());
    }

    @Test
    void resolvesFirstMatchingNamespace() {
        var intent = new AtomicIntent("test", "ns-b", Set.of());
        IntentNormaliser normaliser = (text, ns) ->
                "ns-b".equals(ns) ? new IntentResolution.Resolved(intent, ConfidenceScore.of(0.90), Map.of())
                                  : new IntentResolution.Unresolved(text);

        var metadata = new HashMap<String, Object>();
        var ctx = new InterceptContext("test", "user-1", List.of("ns-a", "ns-b"), metadata);
        new IntentResolutionInterceptor(normaliser).intercept(ctx);

        assertEquals("test", metadata.get(RESOLVED_INTENT));
        assertEquals("ns-b", metadata.get(RESOLVED_NAMESPACE));
    }
}
