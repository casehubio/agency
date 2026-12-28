package io.casehub.agency;

import io.casehub.agency.interception.*;
import io.casehub.qhorus.api.spi.DispatchAdvisory;
import io.casehub.qhorus.api.spi.Severity;
import io.casehub.qhorus.api.spi.SuggestedAction;
import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.Test;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class InterceptorChainProducerTest {

    @Test
    void autoDiscoversInterceptorsAndAssemblesChain() {
        var lowPriority = interceptor(50, ctx -> new InterceptResult.PassThrough());
        var highPriority = interceptor(100, ctx -> new InterceptResult.Execute(null, Map.of()));
        var instance = mockInstance(List.of(highPriority, lowPriority));

        var chain = AgencyBeans.interceptorChain(instance);

        var result = chain.evaluate(context("test"));
        assertInstanceOf(InterceptResult.Execute.class, result.terminal());
    }

    @Test
    void chainHasCorrectPriorityOrdering() {
        var order = new java.util.ArrayList<Integer>();
        var a = interceptor(200, ctx -> { order.add(200); return new InterceptResult.PassThrough(); });
        var b = interceptor(50, ctx -> { order.add(50); return new InterceptResult.PassThrough(); });
        var c = interceptor(100, ctx -> { order.add(100); return new InterceptResult.PassThrough(); });

        var chain = AgencyBeans.interceptorChain(mockInstance(List.of(a, b, c)));
        chain.evaluate(context("test"));

        assertEquals(List.of(50, 100, 200), order);
    }

    @Test
    void emptyInterceptorsProducesEmptyChain() {
        var chain = AgencyBeans.interceptorChain(mockInstance(List.of()));

        var result = chain.evaluate(context("test"));
        assertNull(result.terminal());
        assertTrue(result.advisories().isEmpty());
    }

    private static InterceptContext context(String text) {
        return new InterceptContext(text, "trader-1", List.of("fsitrading"), Map.of());
    }

    private static AgentInterceptor interceptor(int priority,
            java.util.function.Function<InterceptContext, InterceptResult> action) {
        return new AgentInterceptor() {
            @Override public InterceptResult intercept(InterceptContext ctx) { return action.apply(ctx); }
            @Override public int priority() { return priority; }
        };
    }

    @SuppressWarnings("unchecked")
    private static Instance<AgentInterceptor> mockInstance(List<AgentInterceptor> interceptors) {
        return new Instance<>() {
            @Override public Instance<AgentInterceptor> select(java.lang.annotation.Annotation... qualifiers) { return this; }
            @Override public <U extends AgentInterceptor> Instance<U> select(Class<U> subtype, java.lang.annotation.Annotation... qualifiers) { return (Instance<U>) this; }
            @Override public <U extends AgentInterceptor> Instance<U> select(jakarta.enterprise.util.TypeLiteral<U> subtype, java.lang.annotation.Annotation... qualifiers) { return (Instance<U>) this; }
            @Override public boolean isUnsatisfied() { return interceptors.isEmpty(); }
            @Override public boolean isResolvable() { return interceptors.size() == 1; }
            @Override public boolean isAmbiguous() { return interceptors.size() > 1; }
            @Override public void destroy(AgentInterceptor instance) {}
            @Override public Handle<AgentInterceptor> getHandle() { return null; }
            @Override public Iterable<? extends Handle<AgentInterceptor>> handles() { return List.of(); }
            @Override public AgentInterceptor get() { return interceptors.get(0); }
            @Override public Iterator<AgentInterceptor> iterator() { return interceptors.iterator(); }
            @Override public Stream<AgentInterceptor> stream() { return interceptors.stream(); }
        };
    }
}
