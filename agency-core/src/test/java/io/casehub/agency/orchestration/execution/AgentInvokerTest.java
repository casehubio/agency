package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class AgentInvokerTest {

    @Test
    void withFallbackUsesStatusNotStringPrefix() {
        var fallbackCalled = new AtomicBoolean(false);

        AgentInvoker<String> primary = (agent, state) ->
            Uni.createFrom().item(new AgentResult(
                agent, "Cannot handle this agent type",
                Duration.ZERO, AgentResult.AgentResultStatus.UNSUPPORTED));

        AgentInvoker<String> fallback = (agent, state) -> {
            fallbackCalled.set(true);
            return Uni.createFrom().item(AgentResult.success(agent, "handled"));
        };

        var combined = primary.withFallback(fallback);
        var agent = AgentRef.external("test", null);
        var result = combined.invoke(agent, "ctx").await().atMost(Duration.ofSeconds(2));

        assertThat(fallbackCalled.get()).isTrue();
        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.SUCCESS);
    }

    @Test
    void defaultInvokerReturnsUnsupportedForUnhandledVariants() {
        var invoker = AgentInvoker.<String>defaultInvoker();
        var worker = new AgentRef.WorkerAgent(null);

        var result = invoker.invoke(worker, "ctx").await().atMost(Duration.ofSeconds(2));

        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.UNSUPPORTED);
    }
}
