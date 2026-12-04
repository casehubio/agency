package io.casehub.agency.orchestration.topology;

import io.casehub.agency.orchestration.loop.DecisionLoopDescriptor;
import io.casehub.agency.orchestration.loop.DecisionLoopEvent;
import io.casehub.agency.orchestration.loop.DecisionLoopFactory;
import io.casehub.agency.orchestration.loop.DecisionOutcome;
import io.casehub.agency.orchestration.swarm.CollectiveReasoningAggregation;
import io.casehub.agency.orchestration.swarm.ExperienceReplayConfig;
import io.casehub.agency.orchestration.swarm.SwarmContext;
import io.casehub.agency.orchestration.swarm.SwarmExperienceSection;
import io.casehub.agency.orchestration.swarm.SwarmFallbackStrategy;
import io.casehub.agency.orchestration.swarm.SwarmRoutingStrategy;
import io.casehub.agency.summarisation.EventStreamBus;
import io.casehub.api.model.coordination.CommunicationMode;
import io.casehub.api.model.coordination.DecisionScope;
import io.casehub.api.model.coordination.ObservationStrategy;
import io.casehub.api.model.coordination.SwarmCoordinationEvent;
import io.casehub.api.model.coordination.TopologyDescriptor;
import io.casehub.api.model.coordination.TopologyType;
import io.casehub.api.model.stigmergy.SwarmProgress;
import io.casehub.api.spi.stigmergy.SwarmProvisioningAdvisor;
import io.casehub.platform.agent.AgentProvider;
import io.casehub.platform.agent.budget.AutonomyBudgetPolicy;
import io.casehub.platform.agent.budget.BudgetPriority;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CentralisedTopologyTest {

    SwarmContext                          swarmContext;
    CentralisedTopology<SwarmContext>    topology;
    TopologyContext                      topologyContext;

    @BeforeEach
    void setUp() {
        AgentProvider agentProvider = TestAgentProviders.noOp();
        swarmContext = new SwarmContext();
        var experienceSection = new SwarmExperienceSection(ExperienceReplayConfig.defaults());
        var routingStrategy = new SwarmRoutingStrategy(
                agentProvider, experienceSection, 12);
        var aggregation = new CollectiveReasoningAggregation(agentProvider, null);
        SwarmProvisioningAdvisor advisor = ctx ->
                                                   new SwarmProvisioningAdvisor.ProvisioningAdvice(false, null, null, "no-op");

        var fallback = new SwarmFallbackStrategy();
        topology = new CentralisedTopology<>(
                swarmContext,
                routingStrategy,
                aggregation,
                ctx -> new io.casehub.agency.orchestration.termination.TerminationDecision.Continue(),
                List.of("experience-replay"),
                advisor,
                List::of,
                new io.casehub.agency.orchestration.degradation.HeuristicRoutingSummariser(fallback, List::of),
                new io.casehub.agency.orchestration.degradation.HeuristicAggregationSummariser(fallback),
                new io.casehub.agency.orchestration.degradation.HeuristicProvisioningSummariser(fallback, () -> 0, () -> 10),
                e -> {  // swarmEventHandler
                    switch (e) {
                        case SwarmCoordinationEvent.SwarmInitialised s -> swarmContext.onSwarmInitialised(s.experiences(), s.progress());
                        case SwarmCoordinationEvent.RoleChanged r -> swarmContext.onRoleChanged(r.roles(), r.progress());
                        case SwarmCoordinationEvent.TeamChanged t -> swarmContext.onTeamChanged(t.teams(), t.progress());
                        case SwarmCoordinationEvent.ProgressUpdated p -> swarmContext.onProgressUpdated(p.progress());
                        case SwarmCoordinationEvent.MemberCompleted m -> swarmContext.onMemberCompleted(m.agentId());
                        case SwarmCoordinationEvent.ProvisioningChanged p -> swarmContext.onProvisioningChanged(p.currentSize(), p.maxSize());
                    }
                });

        topologyContext = new TopologyContext(
                UUID.randomUUID(),
                new TopologyDescriptor(TopologyType.CENTRALISED, Map.of()),
                agentProvider,
                new DecisionLoopFactory(name -> ctx -> "", new EventStreamBus<>()),
                AutonomyBudgetPolicy.defaults(),
                io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults());
    }

    @Test
    void describeTopology_returns_centralised() {
        var descriptor = topology.describeTopology(UUID.randomUUID());
        assertThat(descriptor.topologyType()).isEqualTo(TopologyType.CENTRALISED);
        assertThat(descriptor.agentRoles()).isEmpty();
    }

    @Test
    void configure_returns_single_loop_descriptor() {
        var runtime = topology.configure(topologyContext);
        assertThat(runtime.plan().loopDescriptors()).hasSize(3);

        DecisionLoopDescriptor teamFormation = runtime.plan().loopDescriptors().stream()
                                                   .filter(d -> d.name().equals("centralised-team-formation"))
                                                   .findFirst().orElseThrow();
        assertThat(teamFormation.observationStrategy()).isEqualTo(ObservationStrategy.EVENT_DRIVEN);
        assertThat(teamFormation.scope()).isEqualTo(DecisionScope.FULL_AUTONOMY);
        assertThat(teamFormation.communicationMode()).isEqualTo(CommunicationMode.BROADCAST);
        assertThat(teamFormation.budgetPriority()).isEqualTo(BudgetPriority.RESERVED);
        assertThat(teamFormation.promptSectionNames()).containsExactly("experience-replay");

        DecisionLoopDescriptor reasoning = runtime.plan().loopDescriptors().stream()
                                               .filter(d -> d.name().equals("centralised-collective-reasoning"))
                                               .findFirst().orElseThrow();
        assertThat(reasoning.scope()).isEqualTo(DecisionScope.FULL_AUTONOMY);
        assertThat(reasoning.budgetPriority()).isEqualTo(BudgetPriority.RESERVED);

        DecisionLoopDescriptor provisioning = runtime.plan().loopDescriptors().stream()
                                                  .filter(d -> d.name().equals("centralised-provisioning"))
                                                  .findFirst().orElseThrow();
        assertThat(provisioning.observationStrategy()).isEqualTo(ObservationStrategy.TICK_DRIVEN);
        assertThat(provisioning.budgetPriority()).isEqualTo(BudgetPriority.RESERVED);
    }

    @Test
    void configure_returns_non_null_executor() {
        var runtime = topology.configure(topologyContext);
        assertThat(runtime.plan().executor()).isNotNull();
    }

    @Test
    void configure_pool_has_correct_topologyId_and_policy() {
        var runtime = topology.configure(topologyContext);
        assertThat(runtime.plan().pool()).isNotNull();
        assertThat(runtime.plan().pool().topologyId()).endsWith("-CENTRALISED");
        assertThat(runtime.plan().pool().callsUsed()).isZero();
    }


    @Test
    void configure_creates_three_loops() {
        var runtime = (CentralisedTopology.CentralisedRuntime) topology.configure(topologyContext);
        assertThat(runtime.loops()).hasSize(3);
        assertThat(runtime.loops().stream().map(l -> l.descriptor().name()))
                .containsExactly(
                        "centralised-team-formation",
                        "centralised-collective-reasoning",
                        "centralised-provisioning");
    }

    @Test
    void onSwarmEvent_feeds_provisioning_observation_after_configure() {
        var runtime = topology.configure(topologyContext);
        runtime.onSwarmEvent(new SwarmCoordinationEvent.ProvisioningChanged(UUID.randomUUID(), 5, 10));
        assertThat(swarmContext.currentSize()).isEqualTo(5);
        assertThat(swarmContext.maxSize()).isEqualTo(10);
    }

    @Test
    void onSwarmEvent_feeds_progress_to_all_loops_after_configure() {
        var runtime = topology.configure(topologyContext);
        var progress = new SwarmProgress(0.5, 0.3, 0.8, java.time.Instant.now());
        runtime.onSwarmEvent(new SwarmCoordinationEvent.ProgressUpdated(UUID.randomUUID(), progress));
        assertThat(swarmContext.swarmProgress()).isEqualTo(progress);
    }

    @Test
    void onSwarmEvent_feeds_member_completed_after_configure() {
        var runtime = topology.configure(topologyContext);
        runtime.onSwarmEvent(new SwarmCoordinationEvent.MemberCompleted(UUID.randomUUID(), "agent-x", null));
        assertThat(swarmContext.completedMembers()).contains("agent-x");
    }

    @Test
    void onSwarmEvent_updates_context_on_progress() {
        var runtime = topology.configure(topologyContext);
        var progress = new SwarmProgress(0.5, 0.3, 0.8, java.time.Instant.now());
        runtime.onSwarmEvent(new SwarmCoordinationEvent.ProgressUpdated(UUID.randomUUID(), progress));
        assertThat(swarmContext.swarmProgress()).isEqualTo(progress);
    }

    @Test
    void onSwarmEvent_updates_context_on_member_completed() {
        var runtime = topology.configure(topologyContext);
        runtime.onSwarmEvent(new SwarmCoordinationEvent.MemberCompleted(UUID.randomUUID(), "agent-x", null));
        assertThat(swarmContext.completedMembers()).contains("agent-x");
    }

    @Test
    void onSwarmEvent_updates_context_on_provisioning_changed() {
        var runtime = topology.configure(topologyContext);
        runtime.onSwarmEvent(new SwarmCoordinationEvent.ProvisioningChanged(UUID.randomUUID(), 3, 10));
        assertThat(swarmContext.currentSize()).isEqualTo(3);
        assertThat(swarmContext.maxSize()).isEqualTo(10);
    }

    @Test
    void onFeedback_does_not_throw() {
        var runtime = topology.configure(topologyContext);
        var feedback = new CoordinationFeedback(
                "agent-1",
                new DecisionOutcome.WriteBack(List.of(), List.of(), List.of()),
                FeedbackSignal.SUCCESS);
        runtime.onFeedback(feedback);
    }

    @Test
    void executor_handles_scope_gated_outcome() throws Exception {
        var runtime = topology.configure(topologyContext);
        var gated = new DecisionOutcome.ScopeGated(
                io.casehub.api.model.coordination.DecisionType.PROVISIONING,
                new DecisionOutcome.WriteBack(List.of(), List.of(), List.of()));

        var feedback = runtime.plan().executor()
                           .execute("coordinator", gated, topologyContext)
                           .toCompletableFuture().get();

        assertThat(feedback.signal()).isEqualTo(FeedbackSignal.SCOPE_VIOLATION);
        assertThat(feedback.agentId()).isEqualTo("coordinator");
    }

    @Test
    void executor_handles_provision_outcome() throws Exception {
        var runtime = topology.configure(topologyContext);
        var advice = new io.casehub.api.spi.stigmergy.SwarmProvisioningAdvisor.ProvisioningAdvice(
                true, null, null, "scale up");
        var provision = new DecisionOutcome.Provision(advice);

        var feedback = runtime.plan().executor()
                           .execute("coordinator", provision, topologyContext)
                           .toCompletableFuture().get();

        assertThat(feedback.signal()).isEqualTo(FeedbackSignal.SUCCESS);
        assertThat(feedback.agentId()).isEqualTo("coordinator");
    }

    @Test
    void configure_wires_tokenRecorder_on_routing_strategy() {
        var runtime = topology.configure(topologyContext);

        assertThat(topology.routingStrategy())
                .extracting("tokenRecorder")
                .isNotNull();
    }

    @Test
    void configure_wires_tokenRecorder_on_aggregation() {
        var runtime = topology.configure(topologyContext);

        assertThat(topology.aggregationStrategy())
                .extracting("tokenRecorder")
                .isNotNull();
    }

    @Test
    void configure_uses_topology_loopEventSink_when_set() {
        var captured = new java.util.ArrayList<DecisionLoopEvent>();
        topology.loopEventSink(captured::add);
        topology.configure(topologyContext);

        assertThat(captured)
                .filteredOn(e -> e instanceof DecisionLoopEvent.LoopTriggered)
                .hasSize(3);
    }

    @Test
    void configure_prefers_topology_sink_over_context_sink() {
        var topologySinkEvents = new java.util.ArrayList<DecisionLoopEvent>();
        var contextSinkEvents  = new java.util.ArrayList<DecisionLoopEvent>();

        topology.loopEventSink(topologySinkEvents::add);

        var ctxWithSink = new TopologyContext(
                topologyContext.caseId(), topologyContext.descriptor(),
                topologyContext.agentProvider(), topologyContext.loopFactory(),
                topologyContext.budgetPolicy(), topologyContext.degradationPolicy(),
                null, null, null, contextSinkEvents::add);
        topology.configure(ctxWithSink);

        assertThat(topologySinkEvents).isNotEmpty();
        assertThat(contextSinkEvents).isEmpty();
    }


    @Test
    void two_configures_produce_independent_runtimes() {
        var ctx1 = new TopologyContext(
                UUID.randomUUID(),
                new TopologyDescriptor(TopologyType.CENTRALISED, Map.of()),
                topologyContext.agentProvider(),
                topologyContext.loopFactory(),
                AutonomyBudgetPolicy.defaults(),
                io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults());
        var ctx2 = new TopologyContext(
                UUID.randomUUID(),
                new TopologyDescriptor(TopologyType.CENTRALISED, Map.of()),
                topologyContext.agentProvider(),
                topologyContext.loopFactory(),
                AutonomyBudgetPolicy.defaults(),
                io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults());

        SwarmAwareRuntime runtime1 = topology.configure(ctx1);
        SwarmAwareRuntime runtime2 = topology.configure(ctx2);

        assertThat(runtime1).isNotSameAs(runtime2);
        assertThat(runtime1.plan().pool().topologyId())
                .isNotEqualTo(runtime2.plan().pool().topologyId());
    }
}
