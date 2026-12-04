package io.casehub.agency.orchestration.topology;

import io.casehub.agency.orchestration.loop.DecisionLoopDescriptor;
import io.casehub.agency.orchestration.loop.DecisionLoopFactory;
import io.casehub.agency.summarisation.EventStreamBus;
import io.casehub.api.model.coordination.AgentRole;
import io.casehub.api.model.coordination.CommunicationMode;
import io.casehub.api.model.coordination.DecisionScope;
import io.casehub.api.model.coordination.ObservationStrategy;
import io.casehub.api.model.coordination.StructuralRole;
import io.casehub.api.model.coordination.TopologyDescriptor;
import io.casehub.api.model.coordination.TopologyType;
import io.casehub.platform.agent.budget.AutonomyBudgetPolicy;
import io.casehub.platform.agent.budget.BudgetPriority;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class HierarchicalTopologyTest {

    Map<String, AgentRole> agentRoles;
    HierarchicalTopology topology;
    TopologyContext topologyContext;

    @BeforeEach
    void setUp() {
        agentRoles = Map.of(
            "root", AgentRole.of("root", StructuralRole.INITIATOR),
            "middle", AgentRole.of("middle", StructuralRole.CONTRACTOR),
            "leaf", AgentRole.of("leaf", StructuralRole.CONTRACTOR));

        Map<String, String> parentMap = Map.of(
            "middle", "root",
            "leaf", "middle");

        topology = new HierarchicalTopology(agentRoles, parentMap);

        topologyContext = new TopologyContext(
            UUID.randomUUID(),
            new TopologyDescriptor(TopologyType.HIERARCHICAL, agentRoles),
            TestAgentProviders.noOp(),
            new DecisionLoopFactory(name -> ctx -> "", new EventStreamBus<>()),
            AutonomyBudgetPolicy.defaults(),
            io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults());
    }

    @Test
    void describeTopology_returns_hierarchical() {
        var descriptor = topology.describeTopology(UUID.randomUUID());
        assertThat(descriptor.topologyType()).isEqualTo(TopologyType.HIERARCHICAL);
    }

    @Test
    void configure_returns_one_loop_per_agent() {
        var runtime = topology.configure(topologyContext);
        assertThat(runtime.plan().loopDescriptors()).hasSize(3);
    }

    @Test
    void root_has_full_autonomy_and_broadcast() {
        var runtime = topology.configure(topologyContext);
        DecisionLoopDescriptor root = runtime.plan().loopDescriptors().stream()
            .filter(d -> d.name().equals("hierarchical-root"))
            .findFirst().orElseThrow();
        assertThat(root.scope()).isEqualTo(DecisionScope.FULL_AUTONOMY);
        assertThat(root.observationStrategy()).isEqualTo(ObservationStrategy.EVENT_DRIVEN);
        assertThat(root.communicationMode()).isEqualTo(CommunicationMode.BROADCAST);
        assertThat(root.budgetPriority()).isEqualTo(BudgetPriority.RESERVED);
    }

    @Test
    void intermediate_has_task_adaptation() {
        var runtime = topology.configure(topologyContext);
        DecisionLoopDescriptor middle = runtime.plan().loopDescriptors().stream()
            .filter(d -> d.name().equals("hierarchical-middle"))
            .findFirst().orElseThrow();
        assertThat(middle.scope()).isEqualTo(DecisionScope.TASK_ADAPTATION);
        assertThat(middle.observationStrategy()).isEqualTo(ObservationStrategy.TICK_DRIVEN);
        assertThat(middle.communicationMode()).isEqualTo(CommunicationMode.DIRECT_MESSAGING);
        assertThat(middle.budgetPriority()).isEqualTo(BudgetPriority.NORMAL);
    }

    @Test
    void leaf_has_stimulus_driven() {
        var runtime = topology.configure(topologyContext);
        DecisionLoopDescriptor leaf = runtime.plan().loopDescriptors().stream()
            .filter(d -> d.name().equals("hierarchical-leaf"))
            .findFirst().orElseThrow();
        assertThat(leaf.scope()).isEqualTo(DecisionScope.STIMULUS_DRIVEN);
        assertThat(leaf.observationStrategy()).isEqualTo(ObservationStrategy.EVENT_DRIVEN);
        assertThat(leaf.communicationMode()).isEqualTo(CommunicationMode.STIGMERGY);
        assertThat(leaf.budgetPriority()).isEqualTo(BudgetPriority.NORMAL);
    }

    @Test
    void configure_pool_has_correct_topologyId_and_policy() {
        var runtime = topology.configure(topologyContext);
        assertThat(runtime.plan().pool()).isNotNull();
        assertThat(runtime.plan().pool().topologyId()).endsWith("-HIERARCHICAL");
        assertThat(runtime.plan().pool().callsUsed()).isZero();
    }


    @Test
    void constructor_rejects_dangling_parent_reference() {
        Map<String, AgentRole> roles = Map.of(
                "a", AgentRole.of("a", StructuralRole.CONTRACTOR),
                "b", AgentRole.of("b", StructuralRole.CONTRACTOR));
        Map<String, String> dangling = Map.of("a", "phantom");

        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                                       .isThrownBy(() -> new HierarchicalTopology(roles, dangling))
                                       .withMessageContaining("phantom");
    }

    @Test
    void constructor_rejects_cyclic_parentMap() {
        Map<String, AgentRole> roles = Map.of(
                "a", AgentRole.of("a", StructuralRole.CONTRACTOR),
                "b", AgentRole.of("b", StructuralRole.CONTRACTOR));
        Map<String, String> cyclic = Map.of("a", "b", "b", "a");

        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                                       .isThrownBy(() -> new HierarchicalTopology(roles, cyclic))
                                       .withMessageContaining("Cycle");
    }
}
