package io.casehub.agency.orchestration.topology;

import io.casehub.agency.orchestration.loop.DecisionLoopDescriptor;
import io.casehub.agency.orchestration.loop.DecisionLoopFactory;
import io.casehub.agency.orchestration.loop.DecisionOutcome;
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

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class GraduatedTopologyTest {

    Map<String, AgentRole> agentRoles;
    GraduationState graduationState;
    GraduatedTopology topology;
    TopologyContext topologyContext;

    @BeforeEach
    void setUp() {
        agentRoles = Map.of(
            "agent-1", AgentRole.of("worker", StructuralRole.PEER),
            "agent-2", AgentRole.of("worker", StructuralRole.PEER));

        graduationState = new GraduationState(
            Map.of("agent-1", DecisionScope.STIMULUS_DRIVEN,
                   "agent-2", DecisionScope.TASK_ADAPTATION), 5);

        topology = new GraduatedTopology(agentRoles, () -> new GraduationState(
            Map.of("agent-1", DecisionScope.STIMULUS_DRIVEN,
                   "agent-2", DecisionScope.TASK_ADAPTATION), 5));

        topologyContext = new TopologyContext(
            UUID.randomUUID(),
            new TopologyDescriptor(TopologyType.GRADUATED, agentRoles),
            TestAgentProviders.noOp(),
            new DecisionLoopFactory(name -> ctx -> "", new EventStreamBus<>()),
            AutonomyBudgetPolicy.defaults(),
            io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults());
    }

    @Test
    void describeTopology_returns_graduated() {
        var descriptor = topology.describeTopology(UUID.randomUUID());
        assertThat(descriptor.topologyType()).isEqualTo(TopologyType.GRADUATED);
    }

    @Test
    void configure_returns_one_loop_per_agent() {
        var runtime = topology.configure(topologyContext);
        assertThat(runtime.plan().loopDescriptors()).hasSize(2);
    }

    @Test
    void configure_uses_graduation_state_for_scope() {
        var runtime = topology.configure(topologyContext);
        DecisionLoopDescriptor d1 = runtime.plan().loopDescriptors().stream()
            .filter(d -> d.name().equals("graduated-agent-1"))
            .findFirst().orElseThrow();
        assertThat(d1.scope()).isEqualTo(DecisionScope.STIMULUS_DRIVEN);

        DecisionLoopDescriptor d2 = runtime.plan().loopDescriptors().stream()
            .filter(d -> d.name().equals("graduated-agent-2"))
            .findFirst().orElseThrow();
        assertThat(d2.scope()).isEqualTo(DecisionScope.TASK_ADAPTATION);
    }

    @Test
    void configure_all_loops_use_event_driven_and_stigmergy() {
        var runtime = topology.configure(topologyContext);
        for (var d : runtime.plan().loopDescriptors()) {
            assertThat(d.observationStrategy()).isEqualTo(ObservationStrategy.EVENT_DRIVEN);
            assertThat(d.communicationMode()).isEqualTo(CommunicationMode.STIGMERGY);
            assertThat(d.budgetPriority()).isEqualTo(BudgetPriority.NORMAL);
        }
    }

    @Test
    void onFeedback_adjusts_graduation_state() {
        var runtime = topology.configure(topologyContext);
        runtime.onFeedback(new CoordinationFeedback(
            "agent-1",
            new DecisionOutcome.WriteBack(List.of(), List.of(), List.of()),
            FeedbackSignal.SCOPE_VIOLATION));
        var graduated = (GraduatedTopology.GraduatedRuntime) runtime;
        assertThat(graduated.graduationState().scopeFor("agent-1")).isEqualTo(DecisionScope.STIMULUS_DRIVEN);
    }

    @Test
    void reconfigure_reflects_scope_change() {
        var runtime = (GraduatedTopology.GraduatedRuntime) topology.configure(topologyContext);
        for (int i = 0; i < 4; i++) {
            runtime.onFeedback(new CoordinationFeedback(
                "agent-1",
                new DecisionOutcome.WriteBack(List.of(), List.of(), List.of()),
                FeedbackSignal.SUCCESS));
        }
        var runtime2 = topology.configure(topologyContext);
        DecisionLoopDescriptor d1 = runtime2.plan().loopDescriptors().stream()
                                        .filter(d -> d.name().equals("graduated-agent-1"))
                                        .findFirst().orElseThrow();
        assertThat(d1.scope())
            .as("Each configure() gets its own GraduationState, so changes to runtime1 don't affect runtime2")
            .isEqualTo(DecisionScope.STIMULUS_DRIVEN);
    }

    @Test
    void configure_pool_has_correct_topologyId_and_policy() {
        var runtime = topology.configure(topologyContext);
        assertThat(runtime.plan().pool()).isNotNull();
        assertThat(runtime.plan().pool().topologyId()).endsWith("-GRADUATED");
        assertThat(runtime.plan().pool().callsUsed()).isZero();
    }

    @Test
    void factory_constructor_produces_independent_graduation_states() {
        var factoryTopology = new GraduatedTopology(agentRoles,
                                                    () -> new GraduationState(
                                                            Map.of("agent-1", DecisionScope.STIMULUS_DRIVEN,
                                                                   "agent-2", DecisionScope.TASK_ADAPTATION), 5));

        var runtime1 = (GraduatedTopology.GraduatedRuntime) factoryTopology.configure(topologyContext);
        var runtime2 = (GraduatedTopology.GraduatedRuntime) factoryTopology.configure(topologyContext);

        // Upgrade agent-1 in runtime1 by recording multiple SUCCESS signals
        for (int i = 0; i < 4; i++) {
            runtime1.onFeedback(new CoordinationFeedback(
                    "agent-1",
                    new DecisionOutcome.WriteBack(List.of(), List.of(), List.of()),
                    FeedbackSignal.SUCCESS));
        }

        assertThat(runtime1.graduationState().scopeFor("agent-1"))
                .as("runtime1 should have upgraded agent-1")
                .isEqualTo(DecisionScope.TASK_ADAPTATION);
        assertThat(runtime2.graduationState().scopeFor("agent-1"))
                .as("runtime2 should still have initial scope — independent state")
                .isEqualTo(DecisionScope.STIMULUS_DRIVEN);
    }
}
