package io.casehub.agency.orchestration.multiswarm;

import io.casehub.api.model.coordination.SwarmCoordinationEvent;
import io.casehub.api.model.coordination.SwarmDescriptor;
import io.casehub.api.model.coordination.TopologyType;
import io.casehub.api.model.stigmergy.SwarmProgress;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

class MultiSwarmTopologyTest {

    TestMultiSwarmRegistry registry;
    MultiSwarmTopology topology;
    UUID caseId;

    @BeforeEach
    void setUp() {
        registry = new TestMultiSwarmRegistry();
        caseId = UUID.randomUUID();
        topology = MultiSwarmTopology.builder()
                .registry(registry)
                .weightedScoring(0.3, 0.6)
                .consistencyChecker(new DomainConsistencyChecker())
                .build();
    }

    @Test
    void describeTopology_returns_multi_swarm() {
        var descriptor = topology.describeTopology(caseId);
        assertThat(descriptor.topologyType()).isEqualTo(TopologyType.MULTI_SWARM);
    }

    @Test
    void builder_rejects_null_registry() {
        assertThatNullPointerException().isThrownBy(() ->
                MultiSwarmTopology.builder()
                        .weightedScoring(0.5, 0.6)
                        .consistencyChecker(new DomainConsistencyChecker())
                        .build());
    }

    @Test
    void registry_listener_creates_scorer_on_registration() {
        var swarmId = UUID.randomUUID();
        registry.register(new SwarmDescriptor(swarmId, caseId, TopologyType.CENTRALISED,
                Set.of("analysis"), Set.of("a1"), null));
        assertThat(topology.hasScorer(swarmId)).isTrue();
    }

    @Test
    void registry_listener_removes_scorer_on_deregistration() {
        var swarmId = UUID.randomUUID();
        registry.register(new SwarmDescriptor(swarmId, caseId, TopologyType.CENTRALISED,
                Set.of("analysis"), Set.of("a1"), null));
        registry.deregister(swarmId);
        assertThat(topology.hasScorer(swarmId)).isFalse();
    }

    @Test
    void onSwarmEvent_publishes_to_bus() {
        var swarmId = UUID.randomUUID();
        registry.register(new SwarmDescriptor(swarmId, caseId, TopologyType.CENTRALISED,
                Set.of("analysis"), Set.of("a1"), null));
        topology.handleSwarmEvent(new SwarmCoordinationEvent.ProgressUpdated(
                swarmId, new SwarmProgress(0.5, 0.5, 0.5, Instant.now())));
        assertThat(topology.signalBus().replayBuffer()).isNotEmpty();
    }

    @Test
    void onSwarmEvent_ignores_unknown_swarm() {
        topology.handleSwarmEvent(new SwarmCoordinationEvent.ProgressUpdated(
                UUID.randomUUID(), new SwarmProgress(0.5, 0.5, 0.5, Instant.now())));
        assertThat(topology.signalBus().replayBuffer()).isEmpty();
    }

    @Test
    void getScorer_returns_scorer_for_registered_swarm() {
        var swarmId = UUID.randomUUID();
        registry.register(new SwarmDescriptor(swarmId, caseId, TopologyType.CENTRALISED,
                Set.of("analysis"), Set.of("a1"), null));
        assertThat(topology.getScorer(swarmId)).isNotNull();
    }

    @Test
    void finding_signal_expands_belief_set() throws InterruptedException {
        var swarmA = UUID.randomUUID();
        var swarmB = UUID.randomUUID();
        registry.register(new SwarmDescriptor(swarmA, caseId, TopologyType.CENTRALISED,
                Set.of("analysis"), Set.of("a1"), null));
        registry.register(new SwarmDescriptor(swarmB, caseId, TopologyType.CENTRALISED,
                Set.of("analysis"), Set.of("b1"), null));

        topology.signalBus().publish(new MultiSwarmSignal.Finding(swarmA,
                Set.of("analysis"), System.currentTimeMillis(),
                "system-health", "node-7:degraded", 0.9, Map.of()));

        Thread.sleep(200);
        assertThat(topology.currentBeliefs().isEmpty()).isFalse();
    }

    @Test
    void deregistration_cleans_up_beliefs() throws InterruptedException {
        var swarmA = UUID.randomUUID();
        var swarmB = UUID.randomUUID();
        registry.register(new SwarmDescriptor(swarmA, caseId, TopologyType.CENTRALISED,
                Set.of("analysis"), Set.of("a1"), null));
        registry.register(new SwarmDescriptor(swarmB, caseId, TopologyType.CENTRALISED,
                Set.of("analysis"), Set.of("b1"), null));

        topology.signalBus().publish(new MultiSwarmSignal.Finding(swarmA,
                Set.of("analysis"), System.currentTimeMillis(),
                "system-health", "node-7:degraded", 0.9, Map.of()));

        Thread.sleep(200);
        assertThat(topology.currentBeliefs().isEmpty()).isFalse();

        registry.deregister(swarmA);
        assertThat(topology.currentBeliefs().all().stream()
                .noneMatch(b -> b.value().swarmId().equals(swarmA))).isTrue();
    }


    @Test
    void isAllComplete_false_until_all_members_completed() {
        var swarmId = UUID.randomUUID();
        registry.register(new SwarmDescriptor(swarmId, caseId, TopologyType.CENTRALISED,
                                              Set.of("analysis"), Set.of("agent-1", "agent-2", "agent-3"), null));

        // Complete first agent — should NOT mark swarm complete
        topology.handleSwarmEvent(new SwarmCoordinationEvent.MemberCompleted(swarmId, "agent-1", "done"));
        assertThat(topology.isAllComplete()).isFalse();

        // Complete second agent — still not complete
        topology.handleSwarmEvent(new SwarmCoordinationEvent.MemberCompleted(swarmId, "agent-2", "done"));
        assertThat(topology.isAllComplete()).isFalse();

        // Complete third agent — now all done
        topology.handleSwarmEvent(new SwarmCoordinationEvent.MemberCompleted(swarmId, "agent-3", "done"));
        assertThat(topology.isAllComplete()).isTrue();
    }

    @Test
    void drainNotifications_does_not_lose_concurrent_adds() throws Exception {
        var swarmA = UUID.randomUUID();
        var swarmB = UUID.randomUUID();
        registry.register(new SwarmDescriptor(swarmA, caseId, TopologyType.CENTRALISED,
                                              Set.of("analysis"), Set.of("a1"), null));
        registry.register(new SwarmDescriptor(swarmB, caseId, TopologyType.CENTRALISED,
                                              Set.of("analysis"), Set.of("b1"), null));

// Publish contradicting findings to generate CONFLICT notifications
        topology.signalBus().publish(new MultiSwarmSignal.Finding(swarmA,
                                                                  Set.of("analysis"), System.currentTimeMillis(),
                                                                  "domain", "node-1:healthy", 0.9, Map.of()));
        topology.signalBus().publish(new MultiSwarmSignal.Finding(swarmB,
                                                                  Set.of("analysis"), System.currentTimeMillis(),
                                                                  "domain", "node-1:degraded", 0.9, Map.of()));

// Wait for async processing
        Thread.sleep(500);

// All notifications should be drainable and drain should be idempotent
        var drained = topology.drainNotifications();
        assertThat(drained).isNotEmpty();

// Second drain should be empty — nothing lost, nothing duplicated
        var secondDrain = topology.drainNotifications();
        assertThat(secondDrain).isEmpty();
    }

    @Test
    void escalation_uses_per_swarm_conflict_level_not_global() throws InterruptedException {
        var recordedLevels    = new java.util.concurrent.CopyOnWriteArrayList<Double>();
        var recordingRegistry = new TestMultiSwarmRegistry();
        var recordingTopology = MultiSwarmTopology.builder()
                                                  .registry(recordingRegistry)
                                                  .scorerFactory(() -> new WeightedRelevanceScorer(0.1))
                                                  .gateFactory(() -> new EscalationGate() {
                                                      @Override
                                                      public double escalationProbability(double conflictLevel, double resourceContention, double dependencyStrength) {
                                                          recordedLevels.add(conflictLevel);
                                                          return 0.0;
                                                      }

                                                      @Override
                                                      public double threshold() {return 1.0;}

                                                      @Override
                                                      public void learnEscalated(double c, double r, double d) {}

                                                      @Override
                                                      public void learnNotEscalated(double c, double r, double d) {}
                                                  })
                                                  .consistencyChecker(new DomainConsistencyChecker())
                                                  .build();

        var sA = UUID.randomUUID();
        var sB = UUID.randomUUID();
        var sC = UUID.randomUUID();
// A and C share "analysis" — findings between them will generate CONFLICT notifications
        recordingRegistry.register(new SwarmDescriptor(sA, caseId, TopologyType.CENTRALISED,
                                                       Set.of("analysis"), Set.of("a1"), null));
        recordingRegistry.register(new SwarmDescriptor(sB, caseId, TopologyType.CENTRALISED,
                                                       Set.of("monitoring"), Set.of("b1"), null));
        recordingRegistry.register(new SwarmDescriptor(sC, caseId, TopologyType.CENTRALISED,
                                                       Set.of("analysis"), Set.of("c1"), null));

// Generate CONFLICT notifications between A and C
        recordingTopology.signalBus().publish(new MultiSwarmSignal.Finding(sA,
                                                                           Set.of("analysis"), System.currentTimeMillis(),
                                                                           "domain", "node-7:healthy", 0.9, Map.of()));
        recordingTopology.signalBus().publish(new MultiSwarmSignal.Finding(sC,
                                                                           Set.of("analysis"), System.currentTimeMillis(),
                                                                           "domain", "node-7:degraded", 0.9, Map.of()));

        Thread.sleep(300);

// pendingNotifications now has A↔C conflict notifications but nothing involving B.
// Fire progress from B — the gate records the conflictLevel it receives.
        recordedLevels.clear();
        recordingTopology.handleSwarmEvent(new SwarmCoordinationEvent.ProgressUpdated(
                sB, new SwarmProgress(0.5, 0.5, 0.5, Instant.now())));

        Thread.sleep(100);

// Gate is called for A and C (the other two swarms).
// With the global bug: conflictLevel = pendingNotifications.size() / 3 > 0
// With per-swarm fix: B has no notifications, so conflictLevel for each should be 0.
        assertThat(recordedLevels).hasSize(2);
        assertThat(recordedLevels)
                .as("Conflict level seen by B's gates should be 0 — B has no conflicts")
                .allMatch(level -> level == 0.0);

        recordingTopology.close();
    }

    @Test
    void conflict_notification_targets_belief_owning_swarm() throws InterruptedException {
        var conflictTopology = MultiSwarmTopology.builder()
                                                 .registry(registry)
                                                 .weightedScoring(0.1, 1.0)
                                                 .consistencyChecker(new DomainConsistencyChecker())
                                                 .build();

        var swarmA = UUID.randomUUID();
        var swarmB = UUID.randomUUID();
        var swarmC = UUID.randomUUID();
        // All share "analysis" so findings cross-pollinate
        registry.register(new SwarmDescriptor(swarmA, caseId, TopologyType.CENTRALISED,
                                              Set.of("analysis"), Set.of("a1"), null));
        registry.register(new SwarmDescriptor(swarmB, caseId, TopologyType.CENTRALISED,
                                              Set.of("analysis"), Set.of("b1"), null));
        registry.register(new SwarmDescriptor(swarmC, caseId, TopologyType.CENTRALISED,
                                              Set.of("analysis"), Set.of("c1"), null));

        // B publishes a finding that becomes a belief
        conflictTopology.signalBus().publish(new MultiSwarmSignal.Finding(swarmB,
                                                                          Set.of("analysis"), System.currentTimeMillis(),
                                                                          "domain", "node-7:healthy", 0.8, Map.of()));
        Thread.sleep(200);

        // A publishes a contradicting finding — B's belief should be contracted.
        // The CONFLICT notification should target B (the belief owner), not whatever
        // swarm the relevance scorer iteration happened to reach first.
        conflictTopology.signalBus().publish(new MultiSwarmSignal.Finding(swarmA,
                                                                          Set.of("analysis"), System.currentTimeMillis(),
                                                                          "domain", "node-7:degraded", 0.9, Map.of()));
        Thread.sleep(200);

        var notifications = conflictTopology.drainNotifications();
        var conflictNotifications = notifications.stream()
                                                 .filter(n -> n.type() == NotificationType.CONFLICT)
                                                 .toList();

        // There should be a conflict notification from A targeting B (B owned the contracted belief)
        assertThat(conflictNotifications)
                .as("Conflict notification should target the belief-owning swarm (B)")
                .anyMatch(n -> n.sourceSwarmId().equals(swarmA) && n.targetSwarmId().equals(swarmB));

        // There should NOT be a conflict notification targeting C (C had no belief to contract)
        assertThat(conflictNotifications)
                .as("C had no belief — should not receive conflict notification")
                .noneMatch(n -> n.targetSwarmId().equals(swarmC)
                                && n.sourceSwarmId().equals(swarmA)
                                && n.type() == NotificationType.CONFLICT);

        conflictTopology.close();
    }


    @Test
    void close_does_not_throw() {
        topology.close();
    }
}
