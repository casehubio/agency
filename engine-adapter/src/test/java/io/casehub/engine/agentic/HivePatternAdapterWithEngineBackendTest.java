package io.casehub.engine.agentic;

import static org.assertj.core.api.Assertions.assertThat;

import io.casehub.agency.orchestration.degradation.DegradationPolicy;
import io.casehub.agency.orchestration.loop.DecisionLoopFactory;
import io.casehub.agency.orchestration.loop.DecisionOutcome;
import io.casehub.agency.orchestration.topology.FeedbackSignal;
import io.casehub.agency.orchestration.topology.HivePatternAdapter;
import io.casehub.agency.orchestration.topology.OrchestrationPatternType;
import io.casehub.agency.orchestration.topology.TopologyContext;
import io.casehub.agency.summarisation.EventStreamBus;
import io.casehub.api.model.coordination.AgentRole;
import io.casehub.api.model.coordination.StructuralRole;
import io.casehub.api.model.coordination.TopologyDescriptor;
import io.casehub.api.model.coordination.TopologyType;
import io.casehub.platform.agent.AgentEvent;
import io.casehub.platform.agent.AgentProvider;
import io.casehub.platform.agent.AgentSession;
import io.casehub.platform.agent.AgentSessionConfig;
import io.casehub.platform.agent.AgentSessionInit;
import io.casehub.platform.agent.budget.AutonomyBudgetPolicy;
import io.smallrye.mutiny.Multi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * This module registers {@link EngineHostedBackend} as a ServiceLoader provider, and that backend
 * refuses programmatic execution. Library code that runs a pattern itself must therefore choose its
 * backend explicitly rather than rely on discovery.
 */
class HivePatternAdapterWithEngineBackendTest {

  private static AgentProvider replying(String text) {
    return new AgentProvider() {
      @Override
      public Multi<AgentEvent> invoke(AgentSessionConfig config) {
        return Multi.createFrom()
            .items(
                new AgentEvent.TextDelta(text),
                new AgentEvent.InvocationComplete(
                    10, 5, 0, 0, 0, null, 100L, 80L, null, 0, false, null, null));
      }

      @Override
      public AgentSession openSession(AgentSessionInit init) {
        throw new UnsupportedOperationException("test stub");
      }
    };
  }

  private static TopologyContext context(AgentProvider provider) {
    var roles = new LinkedHashMap<String, AgentRole>();
    roles.put("coordinator", AgentRole.COORDINATOR);
    roles.put("worker-1", AgentRole.of("worker-1", StructuralRole.CONTRACTOR));
    roles.put("worker-2", AgentRole.of("worker-2", StructuralRole.CONTRACTOR));
    return new TopologyContext(
        UUID.randomUUID(),
        new TopologyDescriptor(TopologyType.CENTRALISED, roles),
        provider,
        new DecisionLoopFactory(name -> ctx -> "", new EventStreamBus<>()),
        AutonomyBudgetPolicy.defaults(),
        DegradationPolicy.defaults());
  }

  @ParameterizedTest
  @EnumSource(OrchestrationPatternType.class)
  void reviewPatternRunsWithEngineBackendOnClasspath(OrchestrationPatternType pattern)
      throws Exception {
    var provider = replying("APPROVE");
    var adapter = new HivePatternAdapter(provider);
    var outcome = new DecisionOutcome.WriteBack(List.of(), List.of(), List.of());

    var feedback =
        adapter
            .execute(pattern, "worker-1", outcome, context(provider))
            .toCompletableFuture()
            .get(10, TimeUnit.SECONDS);

    assertThat(feedback.signal()).isEqualTo(FeedbackSignal.SUCCESS);
  }

  @Test
  void engineHostedBackendIsTheDiscoveredDefault() {
    // Guards the premise of the test above: discovery in this module yields the refusing backend.
    var discovered =
        java.util.ServiceLoader.load(
                io.casehub.agency.orchestration.execution.ExecutionBackend.class)
            .findFirst();
    assertThat(discovered).get().isInstanceOf(EngineHostedBackend.class);
  }
}
