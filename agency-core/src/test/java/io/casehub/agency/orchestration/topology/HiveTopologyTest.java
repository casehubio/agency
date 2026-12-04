package io.casehub.agency.orchestration.topology;

import io.casehub.agency.orchestration.loop.DecisionLoopDescriptor;
import io.casehub.agency.orchestration.loop.DecisionLoopFactory;
import io.casehub.agency.summarisation.EventStreamBus;
import io.casehub.api.model.coordination.AgentRole;
import io.casehub.api.model.coordination.CommunicationMode;
import io.casehub.api.model.coordination.DecisionScope;
import io.casehub.api.model.coordination.ObservationStrategy;
import io.casehub.api.model.coordination.StructuralRole;
import io.casehub.api.model.coordination.SwarmCoordinationEvent;
import io.casehub.api.model.coordination.TopologyDescriptor;
import io.casehub.api.model.coordination.TopologyType;
import io.casehub.api.model.stigmergy.BehavioralFingerprint;
import io.casehub.api.model.stigmergy.DetectedRole;
import io.casehub.api.model.stigmergy.SwarmProgress;
import io.casehub.platform.agent.budget.AutonomyBudgetPolicy;
import io.casehub.platform.agent.budget.BudgetPriority;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class HiveTopologyTest {

    Map<String, AgentRole> agentRoles;
    HiveTopology topology;
    TopologyContext topologyContext;

    @BeforeEach
    void setUp() {
        agentRoles = Map.of(
            "supervisor", AgentRole.of("supervisor", StructuralRole.INITIATOR),
            "builder", AgentRole.of("builder", StructuralRole.CONTRACTOR),
            "critic", AgentRole.of("critic", StructuralRole.CONTRACTOR));

        var adapter = new HivePatternAdapter(TestAgentProviders.noOp());
        topology = new HiveTopology(agentRoles, adapter, OrchestrationPatternType.SUPERVISOR);

        topologyContext = new TopologyContext(
            UUID.randomUUID(),
            new TopologyDescriptor(TopologyType.CENTRALISED, agentRoles),
            TestAgentProviders.noOp(),
            new DecisionLoopFactory(name -> ctx -> "", new EventStreamBus<>()),
            AutonomyBudgetPolicy.defaults(),
            io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults());
    }

    @Test
    void describeTopology_returns_centralised() {
        var descriptor = topology.describeTopology(UUID.randomUUID());
        assertThat(descriptor.topologyType()).isEqualTo(TopologyType.CENTRALISED);
        assertThat(descriptor.agentRoles()).hasSize(3);
    }

    @Test
    void configure_returns_coordinator_plus_worker_loops() {
        var runtime = topology.configure(topologyContext);
        assertThat(runtime.plan().loopDescriptors()).hasSize(3);
    }

    @Test
    void configure_coordinator_has_full_autonomy() {
        var runtime = topology.configure(topologyContext);
        DecisionLoopDescriptor coord = runtime.plan().loopDescriptors().stream()
            .filter(d -> d.name().equals("hive-coordinator"))
            .findFirst().orElseThrow();
        assertThat(coord.scope()).isEqualTo(DecisionScope.FULL_AUTONOMY);
        assertThat(coord.observationStrategy()).isEqualTo(ObservationStrategy.EVENT_DRIVEN);
        assertThat(coord.communicationMode()).isEqualTo(CommunicationMode.BROADCAST);
        assertThat(coord.budgetPriority()).isEqualTo(BudgetPriority.RESERVED);
    }

    @Test
    void configure_workers_have_task_adaptation_and_demand_driven() {
        var runtime = topology.configure(topologyContext);
        var workers = runtime.plan().loopDescriptors().stream()
            .filter(d -> d.name().startsWith("hive-worker-"))
            .toList();
        assertThat(workers).hasSize(2);
        for (var d : workers) {
            assertThat(d.scope()).isEqualTo(DecisionScope.TASK_ADAPTATION);
            assertThat(d.observationStrategy()).isEqualTo(ObservationStrategy.DEMAND_DRIVEN);
            assertThat(d.communicationMode()).isEqualTo(CommunicationMode.DIRECT_MESSAGING);
            assertThat(d.budgetPriority()).isEqualTo(BudgetPriority.NORMAL);
        }
    }

    @Test
    void configure_requires_coordinator() {
        var noCoordRoles = Map.of(
            "worker-1", AgentRole.of("worker", StructuralRole.CONTRACTOR));
        var noCoordCtx = new TopologyContext(
            UUID.randomUUID(),
            new TopologyDescriptor(TopologyType.HYBRID, noCoordRoles),
            TestAgentProviders.noOp(),
            new DecisionLoopFactory(name -> ctx -> "", new EventStreamBus<>()),
            AutonomyBudgetPolicy.defaults(),
            io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults());

        assertThatIllegalStateException()
            .isThrownBy(() -> topology.configure(noCoordCtx))
            .withMessageContaining("coordinator");
    }

    @Test
    void configure_pool_has_correct_topologyId_and_policy() {
        var runtime = topology.configure(topologyContext);
        assertThat(runtime.plan().pool()).isNotNull();
        assertThat(runtime.plan().pool().topologyId()).endsWith("-CENTRALISED");
        assertThat(runtime.plan().pool().callsUsed()).isZero();
    }

    @Test
    void configure_capturesGroupIdAndTenancyId() {
        var ctxWithGroup = new TopologyContext(
                UUID.randomUUID(),
                new TopologyDescriptor(TopologyType.CENTRALISED, agentRoles),
                TestAgentProviders.noOp(),
                new DecisionLoopFactory(name -> ctx -> "", new EventStreamBus<>()),
                AutonomyBudgetPolicy.defaults(),
                io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults(),
                null, "group-42", "tenant-1", null);

        var runtime = (HiveTopology.HiveRuntime) topology.configure(ctxWithGroup);

        assertThat(runtime.groupId()).isEqualTo("group-42");
        assertThat(runtime.tenancyId()).isEqualTo("tenant-1");
    }

    @Test
    void configure_withoutGroupId_storesNull() {
        var runtime = (HiveTopology.HiveRuntime) topology.configure(topologyContext);

        assertThat(runtime.groupId()).isNull();
        assertThat(runtime.tenancyId()).isNull();
    }

    @Test
    void onSwarmEvent_noop_when_no_strategy() {
        var runtime = topology.configure(topologyContext);
        var roles = java.util.List.of(new DetectedRole(
                "cluster-1", java.util.Set.of("builder"), BehavioralFingerprint.EMPTY,
                java.util.List.of("coordination"), 5, 0.1));
        runtime.onSwarmEvent(new SwarmCoordinationEvent.RoleChanged(UUID.randomUUID(), roles, SwarmProgress.EMPTY));

        var descriptor = topology.describeTopology(UUID.randomUUID());
        assertThat(descriptor.agentRoles()).isEqualTo(agentRoles);
    }

    @Test
    void onSwarmEvent_updates_bridged_role_when_suggestion_changes() {
        var strategy = (io.casehub.api.spi.coordination.RoleBridgingStrategy) detectedRoles ->
                                                                                      detectedRoles.stream()
                                                                                                   .map(dr -> new io.casehub.api.model.coordination.RoleSuggestion(
                                                                                                           dr.roleId(), dr.dominantFeatures().contains("initiator")
                                                                                                                        ? StructuralRole.INITIATOR : StructuralRole.CONTRACTOR,
                                                                                                           null, 0.9, dr))
                                                                                                   .toList();
        var adapter = new HivePatternAdapter(TestAgentProviders.noOp());
        var topo    = new HiveTopology(agentRoles, adapter, OrchestrationPatternType.SUPERVISOR, strategy);

        var bridgingPolicy = new io.casehub.eidos.api.RoleChangePolicy(
                io.casehub.eidos.api.RoleChangePolicy.Mode.AUTO_ABOVE_THRESHOLD, 0.5, 0.3, 3);
        var ctxWithBridging = new TopologyContext(
                java.util.UUID.randomUUID(),
                new TopologyDescriptor(TopologyType.CENTRALISED, agentRoles),
                TestAgentProviders.noOp(),
                new io.casehub.agency.orchestration.loop.DecisionLoopFactory(
                        name -> ctx -> "", new io.casehub.agency.summarisation.EventStreamBus<>()),
                io.casehub.platform.agent.budget.AutonomyBudgetPolicy.defaults(),
                io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults(),
                bridgingPolicy, null, null, null);
        var topoRuntime = topo.configure(ctxWithBridging);

        // First event: builder gets INITIATOR role
        var roles1 = java.util.List.of(new io.casehub.api.model.stigmergy.DetectedRole(
                "leader-role", java.util.Set.of("builder"),
                io.casehub.api.model.stigmergy.BehavioralFingerprint.EMPTY,
                java.util.List.of("initiator"), 5, 0.1));
        topoRuntime.onSwarmEvent(new io.casehub.api.model.coordination.SwarmCoordinationEvent.RoleChanged(
                java.util.UUID.randomUUID(), roles1,
                io.casehub.api.model.stigmergy.SwarmProgress.EMPTY));

        var desc1        = ((HiveTopology.HiveRuntime) topoRuntime).describeTopology();
        var builderRole1 = desc1.agentRoles().get("builder");
        assertThat(builderRole1).isNotNull();
        assertThat(builderRole1.structuralRole()).isEqualTo(StructuralRole.INITIATOR);

        // Second event: builder gets CONTRACTOR role (different dominant features)
        var roles2 = java.util.List.of(new io.casehub.api.model.stigmergy.DetectedRole(
                "worker-role", java.util.Set.of("builder"),
                io.casehub.api.model.stigmergy.BehavioralFingerprint.EMPTY,
                java.util.List.of("worker"), 5, 0.1));
        topoRuntime.onSwarmEvent(new io.casehub.api.model.coordination.SwarmCoordinationEvent.RoleChanged(
                java.util.UUID.randomUUID(), roles2,
                io.casehub.api.model.stigmergy.SwarmProgress.EMPTY));

        var desc2        = ((HiveTopology.HiveRuntime) topoRuntime).describeTopology();
        var builderRole2 = desc2.agentRoles().get("builder");
        assertThat(builderRole2).isNotNull();
        assertThat(builderRole2.structuralRole()).isEqualTo(StructuralRole.CONTRACTOR);
    }

    @Test
    void concurrent_onSwarmEvent_does_not_corrupt_bridged_state() throws Exception {
        var strategy = (io.casehub.api.spi.coordination.RoleBridgingStrategy) detectedRoles ->
                                                                                      detectedRoles.stream()
                                                                                                   .map(dr -> new io.casehub.api.model.coordination.RoleSuggestion(
                                                                                                           dr.roleId(), StructuralRole.CONTRACTOR, null, 0.9, dr))
                                                                                                   .toList();
        var adapter = new HivePatternAdapter(TestAgentProviders.noOp());
        var topo    = new HiveTopology(agentRoles, adapter, OrchestrationPatternType.SUPERVISOR, strategy);

        var bridgingPolicy = new io.casehub.eidos.api.RoleChangePolicy(
                io.casehub.eidos.api.RoleChangePolicy.Mode.AUTO_ABOVE_THRESHOLD, 0.5, 0.3, 0);
        var ctxWithBridging = new TopologyContext(
                java.util.UUID.randomUUID(),
                new TopologyDescriptor(TopologyType.CENTRALISED, agentRoles),
                TestAgentProviders.noOp(),
                new io.casehub.agency.orchestration.loop.DecisionLoopFactory(
                        name -> ctx -> "", new io.casehub.agency.summarisation.EventStreamBus<>()),
                io.casehub.platform.agent.budget.AutonomyBudgetPolicy.defaults(),
                io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults(),
                bridgingPolicy, null, null, null);
        var topoRuntime = topo.configure(ctxWithBridging);

        int threadCount = 8;
        int iterations  = 200;
        var barrier     = new java.util.concurrent.CyclicBarrier(threadCount);
        var latch       = new java.util.concurrent.CountDownLatch(threadCount);
        var errors      = new java.util.concurrent.atomic.AtomicReference<Throwable>();

        for (int t = 0; t < threadCount; t++) {
            int threadId = t;
            new Thread(() -> {
                try {
                    barrier.await();
                    for (int i = 0; i < iterations; i++) {
                        var agentId = "agent-" + threadId;
                        var roles = java.util.List.of(new io.casehub.api.model.stigmergy.DetectedRole(
                                "role-" + threadId, java.util.Set.of(agentId),
                                io.casehub.api.model.stigmergy.BehavioralFingerprint.EMPTY,
                                java.util.List.of("feature-" + threadId), 5, 0.1));
                        topoRuntime.onSwarmEvent(new io.casehub.api.model.coordination.SwarmCoordinationEvent.RoleChanged(
                                java.util.UUID.randomUUID(), roles,
                                io.casehub.api.model.stigmergy.SwarmProgress.EMPTY));

                        // Read state concurrently to stress read/write interleaving
                        ((HiveTopology.HiveRuntime) topoRuntime).describeTopology();
                    }
                } catch (Throwable e) {
                    errors.compareAndSet(null, e);
                } finally {
                    latch.countDown();
                }
            }).start();
        }

        assertThat(latch.await(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        if (errors.get() != null) {
            throw new AssertionError("Concurrent onSwarmEvent failed", errors.get());
        }

        // State must be consistent: describeTopology should not throw
        var descriptor = ((HiveTopology.HiveRuntime) topoRuntime).describeTopology();
        assertThat(descriptor).isNotNull();
        assertThat(descriptor.agentRoles()).isNotNull();
    }


}
