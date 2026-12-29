package io.casehub.agency.interception;

import io.casehub.qhorus.api.spi.DispatchAdvisory;
import io.casehub.qhorus.api.spi.Severity;
import io.casehub.qhorus.api.spi.SuggestedAction;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InterceptorChainTest {

    @Test
    void priorityOrdering_interceptorsEvaluateInAscendingOrder() {
        var evaluationOrder = new ArrayList<Integer>();
        var chain = InterceptorChain.of(List.of(
            interceptor(200, () -> { evaluationOrder.add(200); return new InterceptResult.PassThrough(); }),
            interceptor(50, () -> { evaluationOrder.add(50); return new InterceptResult.PassThrough(); }),
            interceptor(100, () -> { evaluationOrder.add(100); return new InterceptResult.PassThrough(); })
        ));

        chain.evaluate(context("test"));
        assertEquals(List.of(50, 100, 200), evaluationOrder);
    }

    @Test
    void firstExecuteWins_laterInterceptorsDoNotEvaluate() {
        var evaluated = new ArrayList<Integer>();
        var chain = InterceptorChain.of(List.of(
            interceptor(100, () -> { evaluated.add(100); return new InterceptResult.Execute(null, Map.of()); }),
            interceptor(200, () -> { evaluated.add(200); return new InterceptResult.PassThrough(); })
        ));

        var result = chain.evaluate(context("test"));
        assertEquals(List.of(100), evaluated);
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
    }

    @Test
    void firstGateWins_laterInterceptorsDoNotEvaluate() {
        var evaluated = new ArrayList<Integer>();
        var chain = InterceptorChain.of(List.of(
            interceptor(100, () -> { evaluated.add(100); return new InterceptResult.Gate(GateType.CONFIRMATION, "confirm", Map.of()); }),
            interceptor(200, () -> { evaluated.add(200); return new InterceptResult.PassThrough(); })
        ));

        var result = chain.evaluate(context("test"));
        assertEquals(List.of(100), evaluated);
        assertInstanceOf(InterceptResult.Gate.class, result.terminal());
    }

    @Test
    void rejectTerminatesChain() {
        var evaluated = new ArrayList<Integer>();
        var chain = InterceptorChain.of(List.of(
            interceptor(100, () -> { evaluated.add(100); return new InterceptResult.Reject("prohibited", Map.of()); }),
            interceptor(200, () -> { evaluated.add(200); return new InterceptResult.PassThrough(); })
        ));

        var result = chain.evaluate(context("test"));
        assertEquals(List.of(100), evaluated);
        assertInstanceOf(InterceptResult.Reject.class, result.terminal());
    }

    @Test
    void adviseCollectedOnlyBeforeTerminal() {
        var advisory1 = new DispatchAdvisory("test", Severity.ADVISORY, "first", Map.of(), SuggestedAction.LOG);
        var advisory2 = new DispatchAdvisory("test", Severity.ADVISORY, "second", Map.of(), SuggestedAction.LOG);
        var chain = InterceptorChain.of(List.of(
            interceptor(50, () -> new InterceptResult.Advise(advisory1)),
            interceptor(100, () -> new InterceptResult.Execute(null, Map.of())),
            interceptor(200, () -> new InterceptResult.Advise(advisory2))
        ));

        var result = chain.evaluate(context("test"));
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
        assertEquals(1, result.advisories().size());
        assertEquals("first", result.advisories().get(0).message());
    }

    @Test
    void allPassThrough_terminalIsNull() {
        var chain = InterceptorChain.of(List.of(
            interceptor(100, InterceptResult.PassThrough::new),
            interceptor(200, InterceptResult.PassThrough::new)
        ));

        var result = chain.evaluate(context("test"));
        assertNull(result.terminal());
        assertTrue(result.advisories().isEmpty());
    }

    @Test
    void emptyChain_terminalIsNull() {
        var chain = InterceptorChain.of(List.of());
        var result = chain.evaluate(context("test"));
        assertNull(result.terminal());
        assertTrue(result.advisories().isEmpty());
    }

    @Test
    void singleInterceptor_eachResultType() {
        var executeChain = InterceptorChain.of(List.of(
            interceptor(100, () -> new InterceptResult.Execute(null, Map.of()))
        ));
        assertInstanceOf(InterceptResult.Execute.class, executeChain.evaluate(context("test")).terminal());

        var gateChain = InterceptorChain.of(List.of(
            interceptor(100, () -> new InterceptResult.Gate(GateType.CONFIRMATION, "test", Map.of()))
        ));
        assertInstanceOf(InterceptResult.Gate.class, gateChain.evaluate(context("test")).terminal());

        var rejectChain = InterceptorChain.of(List.of(
            interceptor(100, () -> new InterceptResult.Reject("no", Map.of()))
        ));
        assertInstanceOf(InterceptResult.Reject.class, rejectChain.evaluate(context("test")).terminal());
    }

    @Test
    void samePriority_deterministicByClassName() {
        var chain = InterceptorChain.of(List.of(
            new NamedInterceptor("B", 100, new InterceptResult.PassThrough()),
            new NamedInterceptor("A", 100, new InterceptResult.Execute(null, Map.of()))
        ));

        var result = chain.evaluate(context("test"));
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
    }

    @Test
    void interceptorException_treatedAsPassThrough() {
        var chain = InterceptorChain.of(List.of(
            interceptor(100, () -> { throw new RuntimeException("boom"); }),
            interceptor(200, () -> new InterceptResult.Execute(null, Map.of()))
        ));

        var result = chain.evaluate(context("test"));
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
    }

    @Test
    void failClosedInterceptorException_producesReject() {
        var chain = InterceptorChain.of(List.of(
                failClosedInterceptor(100, () -> {throw new RuntimeException("governance unavailable");}),
                interceptor(200, () -> new InterceptResult.Execute(null, Map.of()))
                                               ));

        var result = chain.evaluate(context("test"));
        assertInstanceOf(InterceptResult.Reject.class, result.terminal());
        var reject = (InterceptResult.Reject) result.terminal();
        assertTrue(reject.reason().contains("governance unavailable"));
    }

    @Test
    void failOpenInterceptorException_continuesChain() {
        var chain = InterceptorChain.of(List.of(
                interceptor(100, () -> {throw new RuntimeException("transient error");}),
                interceptor(200, () -> new InterceptResult.Execute(null, Map.of()))
                                               ));

        var result = chain.evaluate(context("test"));
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
    }


    private static InterceptContext context(String text) {
        return new InterceptContext(text, "trader-1", List.of("fsitrading"), Map.of());
    }

    private static AgentInterceptor interceptor(int priority, java.util.function.Supplier<InterceptResult> action) {
        return new AgentInterceptor() {
            @Override public InterceptResult intercept(InterceptContext ctx) { return action.get(); }
            @Override public int priority() { return priority; }
        };
    }

    private static AgentInterceptor failClosedInterceptor(int priority, java.util.function.Supplier<InterceptResult> action) {
        return new AgentInterceptor() {
            @Override
            public InterceptResult intercept(InterceptContext ctx) {return action.get();}

            @Override
            public int priority()                                  {return priority;}

            @Override
            public boolean failOpen()                              {return false;}
        };
    }


    record NamedInterceptor(String name, int priority, InterceptResult result) implements AgentInterceptor {
        @Override public InterceptResult intercept(InterceptContext ctx) { return result; }
        @Override public int priority() { return priority; }
    }
}
