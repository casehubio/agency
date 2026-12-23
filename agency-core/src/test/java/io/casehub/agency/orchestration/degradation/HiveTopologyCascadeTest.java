package io.casehub.agency.orchestration.degradation;

import io.casehub.agency.orchestration.topology.HivePatternAdapter;
import io.casehub.agency.orchestration.topology.HiveTopology;
import io.casehub.agency.orchestration.topology.OrchestrationPatternType;
import io.casehub.agency.orchestration.topology.TopologyContext;
import io.casehub.platform.agent.budget.AutonomyBudgetPolicy;
import io.casehub.agency.orchestration.loop.DecisionLoopFactory;
import io.casehub.agency.summarisation.EventStreamBus;
import io.casehub.api.model.coordination.AgentRole;
import io.casehub.api.model.coordination.StructuralRole;
import io.casehub.api.model.coordination.TopologyDescriptor;
import io.casehub.api.model.coordination.TopologyType;
import dev.langchain4j.model.chat.ChatModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class HiveTopologyCascadeTest {

    HiveTopology topology;
    TopologyContext topologyContext;

    @BeforeEach
    void setUp() {
        ChatModel chatModel = mock(ChatModel.class);

        var roles = Map.of(
                "coordinator", AgentRole.of("coordinator", StructuralRole.INITIATOR),
                "worker-1", AgentRole.of("worker-1", StructuralRole.CONTRACTOR),
                "worker-2", AgentRole.of("worker-2", StructuralRole.CONTRACTOR));

        topology = new HiveTopology(roles, new HivePatternAdapter(chatModel), OrchestrationPatternType.DEBATE);

        topologyContext = new TopologyContext(
                UUID.randomUUID(),
                new TopologyDescriptor(TopologyType.CENTRALISED, roles),
                chatModel,
                new DecisionLoopFactory(name -> ctx -> "", new EventStreamBus<>()),
                AutonomyBudgetPolicy.defaults(),
                DegradationPolicy.defaults());
    }

    @Test
    void onDegradation_simplifiesPattern_debateToVoting() {
        var runtime = (HiveTopology.HiveRuntime) topology.configure(topologyContext);
        assertThat(runtime.patternType()).isEqualTo(OrchestrationPatternType.DEBATE);

        runtime.onDegradation(new DegradedEvent("hive-coordinator", "budget", true));
        runtime.onDegradation(new DegradedEvent("hive-worker-worker-1", "budget", true));

        assertThat(runtime.patternType()).isEqualTo(OrchestrationPatternType.VOTING);
    }

    @Test
    void onDegradation_cascadeIsOneWayRatchet() {
        var runtime = (HiveTopology.HiveRuntime) topology.configure(topologyContext);

        runtime.onDegradation(new DegradedEvent("hive-coordinator", "budget", true));
        runtime.onDegradation(new DegradedEvent("hive-worker-worker-1", "budget", true));
        assertThat(runtime.patternType()).isEqualTo(OrchestrationPatternType.VOTING);

        runtime.onDegradation(new DegradedEvent("hive-coordinator", "cleared", false));
        runtime.onDegradation(new DegradedEvent("hive-worker-worker-1", "cleared", false));
        assertThat(runtime.patternType()).isEqualTo(OrchestrationPatternType.VOTING);
    }
}
