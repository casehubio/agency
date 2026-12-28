package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.*;
import io.casehub.platform.api.nlp.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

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
