package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.GateType;
import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;
import org.junit.jupiter.api.Test;

import java.util.*;

import static io.casehub.agency.interception.standard.IntentResolutionInterceptor.*;
import static org.junit.jupiter.api.Assertions.*;

class IntentExecutionInterceptorTest {

    private final ToolMappingRegistry toolRegistry = new ToolMappingRegistry() {
        private final Map<String, ToolMapping> mappings = new HashMap<>();
        @Override public void register(ToolMapping mapping) { mappings.put(mapping.namespace() + ":" + mapping.intentName(), mapping); }
        @Override public Optional<ToolMapping> resolve(String intentName, String namespace) { return Optional.ofNullable(mappings.get(namespace + ":" + intentName)); }
        @Override public Set<ToolMapping> allMappings(String namespace) { return Set.of(); }
    };

    @Test
    void autoExecuteWithToolMapping_returnsExecute() {
        toolRegistry.register(new ToolMapping("show-positions", "trading", "fsitrading:show-positions", Map.of()));
        var interceptor = new IntentExecutionInterceptor(toolRegistry);
        var ctx = contextWith("show-positions", "trading", "AUTO_EXECUTE", 0.98);

        var result = interceptor.intercept(ctx);
        assertInstanceOf(InterceptResult.Execute.class, result);
        assertEquals("fsitrading:show-positions", ((InterceptResult.Execute) result).call().toolName());
    }

    @Test
    void autoExecuteWithoutMapping_returnsPassThrough() {
        var interceptor = new IntentExecutionInterceptor(toolRegistry);
        var ctx = contextWith("unknown-intent", "trading", "AUTO_EXECUTE", 0.98);

        assertInstanceOf(InterceptResult.PassThrough.class, interceptor.intercept(ctx));
    }

    @Test
    void confirmBand_returnsGateConfirmation() {
        var interceptor = new IntentExecutionInterceptor(toolRegistry);
        var ctx = contextWith("halt-orders", "trading", "CONFIRM", 0.85);

        var result = interceptor.intercept(ctx);
        assertInstanceOf(InterceptResult.Gate.class, result);
        assertEquals(GateType.CONFIRMATION, ((InterceptResult.Gate) result).type());
    }

    @Test
    void escalateBand_returnsPassThrough() {
        var interceptor = new IntentExecutionInterceptor(toolRegistry);
        var ctx = contextWith("vague-command", "trading", "ESCALATE", 0.60);

        assertInstanceOf(InterceptResult.PassThrough.class, interceptor.intercept(ctx));
    }

    @Test
    void noResolvedIntent_returnsPassThrough() {
        var interceptor = new IntentExecutionInterceptor(toolRegistry);
        var ctx = new InterceptContext("hello", "user-1", List.of("trading"), new HashMap<>());

        assertInstanceOf(InterceptResult.PassThrough.class, interceptor.intercept(ctx));
    }

    @Test
    void priorityIs200() {
        assertEquals(200, new IntentExecutionInterceptor(toolRegistry).priority());
    }

    private static InterceptContext contextWith(String intent, String namespace, String band, double score) {
        var metadata = new HashMap<String, Object>();
        metadata.put(RESOLVED_INTENT, intent);
        metadata.put(RESOLVED_NAMESPACE, namespace);
        metadata.put(CONFIDENCE_BAND, band);
        metadata.put(CONFIDENCE_SCORE, score);
        return new InterceptContext("test", "user-1", List.of(namespace), metadata);
    }
}
