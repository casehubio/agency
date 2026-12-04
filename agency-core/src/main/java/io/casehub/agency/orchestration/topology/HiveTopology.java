package io.casehub.agency.orchestration.topology;

import io.casehub.agency.orchestration.bridging.BridgedRoleState;
import io.casehub.agency.orchestration.degradation.CascadeDegradationTrigger;
import io.casehub.agency.orchestration.degradation.CascadeHandler;
import io.casehub.agency.orchestration.degradation.CascadeThreshold;
import io.casehub.agency.orchestration.degradation.CompositeDegradationTrigger;
import io.casehub.agency.orchestration.degradation.DegradationTrigger;
import io.casehub.agency.orchestration.degradation.DegradedEvent;
import io.casehub.agency.orchestration.degradation.LatencyDegradationTrigger;
import io.casehub.agency.orchestration.degradation.NoOpHeuristicSummariser;
import io.casehub.agency.orchestration.degradation.PriorityWeightedThreshold;
import io.casehub.agency.orchestration.degradation.SimpleFractionThreshold;
import io.casehub.agency.orchestration.loop.DecisionLoopDescriptor;
import io.casehub.agency.orchestration.loop.DecisionOutcome;
import io.casehub.agency.orchestration.loop.ObservationEvent;
import io.casehub.agency.stigmergy.llm.LlmInvocationPolicy;
import io.casehub.agency.summarisation.ContentSummariser;
import io.casehub.api.model.coordination.AgentRole;
import io.casehub.api.model.coordination.CommunicationMode;
import io.casehub.api.model.coordination.DecisionScope;
import io.casehub.api.model.coordination.ObservationStrategy;
import io.casehub.api.model.coordination.RoleSuggestion;
import io.casehub.api.model.coordination.StructuralRole;
import io.casehub.api.model.coordination.SwarmCoordinationEvent;
import io.casehub.api.model.coordination.TopologyDescriptor;
import io.casehub.api.model.coordination.TopologyType;
import io.casehub.api.spi.coordination.RoleBridgingStrategy;
import io.casehub.eidos.api.RoleChangePolicy;
import io.casehub.platform.agent.budget.AutonomyBudgetPool;
import io.casehub.platform.agent.budget.BudgetPriority;
import io.casehub.platform.api.path.Path;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class HiveTopology implements SwarmAwareTopology {

    private final                                    Map<String, AgentRole>   agentRoles;
    private final                                    HivePatternAdapter       patternAdapter;
    private final                                    OrchestrationPatternType initialPatternType;
    private final @org.jspecify.annotations.Nullable RoleBridgingStrategy     bridgingStrategy;

    public HiveTopology(Map<String, AgentRole> agentRoles,
                        HivePatternAdapter patternAdapter,
                        OrchestrationPatternType patternType,
                        @org.jspecify.annotations.Nullable RoleBridgingStrategy bridgingStrategy) {
        this.agentRoles         = Map.copyOf(Objects.requireNonNull(agentRoles));
        this.patternAdapter     = Objects.requireNonNull(patternAdapter);
        this.initialPatternType = Objects.requireNonNull(patternType);
        this.bridgingStrategy   = bridgingStrategy;
    }

    public HiveTopology(Map<String, AgentRole> agentRoles,
                        HivePatternAdapter patternAdapter,
                        OrchestrationPatternType patternType) {
        this(agentRoles, patternAdapter, patternType, null);
    }

    @Override
    public TopologyDescriptor describeTopology(UUID caseId) {
        return new TopologyDescriptor(TopologyType.CENTRALISED, agentRoles);
    }

    @Override
    public SwarmAwareRuntime configure(TopologyContext context) {
        context.descriptor().coordinatorAgentId()
               .orElseThrow(() -> new IllegalStateException(
                       "HiveTopology requires a coordinator agent (INITIATOR role)"));

        var pool = new AutonomyBudgetPool(context.budgetPolicy(), context.caseId() + "-CENTRALISED");
        var dp   = context.degradationPolicy();

        CascadeThreshold cascadeThreshold = switch (dp.thresholdType()) {
            case SIMPLE_FRACTION -> new SimpleFractionThreshold(dp.cascadeThreshold());
            case PRIORITY_WEIGHTED -> new PriorityWeightedThreshold(dp.cascadeThreshold(), dp.priorityWeights());
        };

        var defaultPolicy = LlmInvocationPolicy.of(java.time.Duration.ofSeconds(5), java.time.Duration.ofSeconds(8), java.time.Duration.ofSeconds(10));

        var coordinatorDescriptor = new DecisionLoopDescriptor(
                "hive-coordinator",
                ObservationStrategy.EVENT_DRIVEN,
                DecisionScope.FULL_AUTONOMY,
                CommunicationMode.BROADCAST,
                BudgetPriority.RESERVED,
                List.of("hive-coordination-strategy", "role-assignments"));

        var workerDescriptors = context.descriptor().agentRoles().entrySet().stream()
                                       .filter(e -> e.getValue().structuralRole() != StructuralRole.INITIATOR)
                                       .map(e -> new DecisionLoopDescriptor(
                                               "hive-worker-" + e.getKey(),
                                               ObservationStrategy.DEMAND_DRIVEN,
                                               DecisionScope.TASK_ADAPTATION,
                                               CommunicationMode.DIRECT_MESSAGING,
                                               BudgetPriority.NORMAL,
                                               List.of("role-context")))
                                       .toList();

        var allDescriptors = new ArrayList<DecisionLoopDescriptor>();
        allDescriptors.add(coordinatorDescriptor);
        allDescriptors.addAll(workerDescriptors);

        var loopPriorities = new LinkedHashMap<String, BudgetPriority>();
        for (var d : allDescriptors) {
            loopPriorities.put(d.name(), d.budgetPriority());
        }

        var triggers    = new LinkedHashMap<String, DegradationTrigger>();
        var heuristics  = new LinkedHashMap<String, ContentSummariser<ObservationEvent, DecisionOutcome>>();
        var cascadeList = new ArrayList<CascadeDegradationTrigger>();

        var coordLatency = LatencyDegradationTrigger.builder(defaultPolicy, dp.toLatencyConfig()).build();
        triggers.put(coordinatorDescriptor.name(), coordLatency);
        heuristics.put(coordinatorDescriptor.name(), new NoOpHeuristicSummariser<>());

        for (var wd : workerDescriptors) {
            var cascade = new CascadeDegradationTrigger();
            cascadeList.add(cascade);
            var latency = LatencyDegradationTrigger.builder(defaultPolicy, dp.toLatencyConfig()).build();
            triggers.put(wd.name(), new CompositeDegradationTrigger(List.of(cascade, latency)));
            heuristics.put(wd.name(), new NoOpHeuristicSummariser<>());
        }

        var runtime = new HiveRuntime(initialPatternType, patternAdapter, bridgingStrategy,
                                      agentRoles, context.groupId(), context.tenancyId(), context.bridgingPolicy());

        var cascadeHandler = new CascadeHandler(cascadeThreshold, loopPriorities, List.copyOf(cascadeList), () -> {
            runtime.degradePattern();
        });
        runtime.setCascadeHandler(cascadeHandler);

        DecisionOutcomeExecutor executor = (agentId, outcome, ctx) ->
                                                   patternAdapter.execute(runtime.patternType(), agentId, outcome, ctx);

        var plan = new CoordinationPlan(allDescriptors, executor, pool, triggers, heuristics);
        runtime.setPlan(plan);

        return runtime;
    }

    public static class HiveRuntime implements SwarmAwareRuntime {

        private final                                       HivePatternAdapter            patternAdapter;
        private final @org.jspecify.annotations.Nullable    RoleBridgingStrategy          bridgingStrategy;
        private final                                       Map<String, AgentRole>        agentRoles;
        private volatile                                    OrchestrationPatternType      patternType;
        private                                             CascadeHandler                cascadeHandler = new CascadeHandler(null, Map.of(), List.of());
        private volatile @org.jspecify.annotations.Nullable String                        groupId;
        private volatile @org.jspecify.annotations.Nullable String                        tenancyId;
        private volatile @org.jspecify.annotations.Nullable RoleChangePolicy              bridgingPolicy;
        private final                                       Map<String, BridgedRoleState> bridgedStates  = new ConcurrentHashMap<>();
        private                                             CoordinationPlan              plan;

        HiveRuntime(OrchestrationPatternType patternType,
                    HivePatternAdapter patternAdapter,
                    @org.jspecify.annotations.Nullable RoleBridgingStrategy bridgingStrategy,
                    Map<String, AgentRole> agentRoles,
                    @org.jspecify.annotations.Nullable String groupId,
                    @org.jspecify.annotations.Nullable String tenancyId,
                    @org.jspecify.annotations.Nullable RoleChangePolicy bridgingPolicy) {
            this.patternType      = patternType;
            this.patternAdapter   = patternAdapter;
            this.bridgingStrategy = bridgingStrategy;
            this.agentRoles       = agentRoles;
            this.groupId          = groupId;
            this.tenancyId        = tenancyId;
            this.bridgingPolicy   = bridgingPolicy;
        }

        void setCascadeHandler(CascadeHandler cascadeHandler) {this.cascadeHandler = cascadeHandler;}

        void setPlan(CoordinationPlan plan)                   {this.plan = plan;}

        @Override
        public CoordinationPlan plan() {return plan;}

        public OrchestrationPatternType patternType()                {return patternType;}

        public @org.jspecify.annotations.Nullable String groupId()   {return groupId;}

        public @org.jspecify.annotations.Nullable String tenancyId() {return tenancyId;}

        public TopologyDescriptor describeTopology() {
            if (bridgedStates.isEmpty()) {
                return new TopologyDescriptor(TopologyType.CENTRALISED, agentRoles);
            }
            var merged = new LinkedHashMap<>(agentRoles);
            bridgedStates.forEach((id, state) -> merged.put(id, state.bridgedRole()));
            return new TopologyDescriptor(TopologyType.CENTRALISED, Map.copyOf(merged));
        }

        void degradePattern() {
            patternType = switch (patternType) {
                case DEBATE -> OrchestrationPatternType.VOTING;
                case VOTING, SUPERVISOR -> OrchestrationPatternType.SUPERVISOR;
            };
        }

        @Override
        public void onSwarmEvent(SwarmCoordinationEvent event) {
            if (event instanceof SwarmCoordinationEvent.RoleChanged changed
                && bridgingStrategy != null && bridgingPolicy != null) {
                var suggestions = bridgingStrategy.map(changed.roles());
                applyBridging(suggestions);
            }
        }

        private synchronized void applyBridging(List<RoleSuggestion> suggestions) {
            if (bridgingPolicy.mode() == RoleChangePolicy.Mode.ADVISORY) {
                return;
            }

            Map<String, Double> latestConfidence = new LinkedHashMap<>();
            for (var suggestion : suggestions) {
                for (String agentId : suggestion.source().memberAgents()) {
                    latestConfidence.merge(agentId, suggestion.confidence(), Math::max);
                }
            }

            Map<String, RoleSuggestion> candidates = new LinkedHashMap<>();
            for (var suggestion : suggestions) {
                if (suggestion.confidence() < bridgingPolicy.minConfidence()) {continue;}
                for (String agentId : suggestion.source().memberAgents()) {
                    candidates.merge(agentId, suggestion, (existing, candidate) ->
                                                                  candidate.confidence() > existing.confidence() ? candidate : existing);
                }
            }

            resolveConflicts(candidates);

            for (var entry : candidates.entrySet()) {
                String         agentId    = entry.getKey();
                RoleSuggestion suggestion = entry.getValue();
                AgentRole      role       = toBridgedRole(suggestion);
                bridgedStates.compute(agentId, (id, existing) ->
                                                       existing != null
                                                       ? existing.withRole(role, suggestion.confidence())
                                                       : new BridgedRoleState(id, role, suggestion.confidence(), 0));
            }

            var toRemove = new ArrayList<String>();
            for (var entry : bridgedStates.entrySet()) {
                if (!candidates.containsKey(entry.getKey())) {
                    double confidence = latestConfidence.getOrDefault(entry.getKey(), 0.0);
                    var    updated    = entry.getValue().withConfidence(confidence);
                    if (updated.demotionEligible(bridgingPolicy)) {
                        toRemove.add(entry.getKey());
                    } else {
                        bridgedStates.put(entry.getKey(), updated);
                    }
                }
            }
            toRemove.forEach(bridgedStates::remove);
        }

        private void resolveConflicts(Map<String, RoleSuggestion> candidates) {
            Map<StructuralRole, List<String>> exclusiveGroups = new LinkedHashMap<>();
            for (var entry : candidates.entrySet()) {
                StructuralRole structural = effectiveStructuralRole(entry.getValue());
                if (structural == StructuralRole.INITIATOR) {
                    exclusiveGroups.computeIfAbsent(structural, k -> new ArrayList<>())
                                   .add(entry.getKey());
                }
            }
            for (var group : exclusiveGroups.values()) {
                if (group.size() > 1) {
                    group.sort((a, b) -> {
                        int cmp = Double.compare(
                                candidates.get(b).confidence(), candidates.get(a).confidence());
                        return cmp != 0 ? cmp : a.compareTo(b);
                    });
                    for (int i = 1; i < group.size(); i++) {
                        candidates.remove(group.get(i));
                    }
                }
            }
        }

        private AgentRole toBridgedRole(RoleSuggestion suggestion) {
            var structural = suggestion.suggestedStructuralRole();
            var platform   = suggestion.suggestedPlatformRole();
            if (platform != null && structural == null) {
                structural = platform.requiredStructuralRole();
            }
            return new AgentRole(Path.parse(suggestion.suggestedName()), structural, platform);
        }

        private @org.jspecify.annotations.Nullable StructuralRole effectiveStructuralRole(RoleSuggestion suggestion) {
            if (suggestion.suggestedStructuralRole() != null) {
                return suggestion.suggestedStructuralRole();
            }
            if (suggestion.suggestedPlatformRole() != null) {
                return suggestion.suggestedPlatformRole().requiredStructuralRole();
            }
            return null;
        }

        @Override
        public void onFeedback(CoordinationFeedback feedback) {
            patternAdapter.onFeedback(patternType, feedback);
        }

        @Override
        public void onDegradation(DegradedEvent event) {cascadeHandler.onDegradation(event);}
    }
}
