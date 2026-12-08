package io.casehub.agency.orchestration.topology;

import io.casehub.agency.orchestration.degradation.CascadeHandler;
import io.casehub.agency.orchestration.degradation.CascadeThreshold;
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
import io.casehub.api.model.coordination.TopologyDescriptor;
import io.casehub.api.model.coordination.TopologyType;
import io.casehub.platform.agent.budget.AutonomyBudgetPool;
import io.casehub.platform.agent.budget.BudgetPriority;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

public class GraduatedTopology implements CoordinationTopology {

    private final Map<String, AgentRole>    agentRoles;
    private final Supplier<GraduationState> graduationStateFactory;

    public GraduatedTopology(Map<String, AgentRole> agentRoles,
                             Supplier<GraduationState> graduationStateFactory) {
        this.agentRoles             = Map.copyOf(Objects.requireNonNull(agentRoles));
        this.graduationStateFactory = Objects.requireNonNull(graduationStateFactory);
    }

    @Deprecated(forRemoval = true)
    public GraduatedTopology(Map<String, AgentRole> agentRoles,
                             GraduationState graduationState) {
        this(agentRoles, () -> Objects.requireNonNull(graduationState));
    }

    @Override
    public TopologyDescriptor describeTopology(UUID caseId) {
        return new TopologyDescriptor(TopologyType.GRADUATED, agentRoles);
    }

    @Override
    public TopologyRuntime configure(TopologyContext context) {
        var graduationState = graduationStateFactory.get();
        var pool            = new AutonomyBudgetPool(context.budgetPolicy(), context.caseId() + "-GRADUATED");
        var dp              = context.degradationPolicy();

        CascadeThreshold cascadeThreshold = switch (dp.thresholdType()) {
            case SIMPLE_FRACTION -> new SimpleFractionThreshold(dp.cascadeThreshold());
            case PRIORITY_WEIGHTED -> new PriorityWeightedThreshold(dp.cascadeThreshold(), dp.priorityWeights());
        };

        var descriptors = context.descriptor().agentRoles().keySet().stream()
                                 .map(agentId -> new DecisionLoopDescriptor(
                                         "graduated-" + agentId,
                                         ObservationStrategy.EVENT_DRIVEN,
                                         graduationState.scopeFor(agentId),
                                         CommunicationMode.STIGMERGY,
                                         BudgetPriority.NORMAL,
                                         List.of("graduated-context")))
                                 .toList();

        var loopPriorities = new LinkedHashMap<String, BudgetPriority>();
        for (var d : descriptors) {
            loopPriorities.put(d.name(), d.budgetPriority());
        }

        var cascadeHandler = new CascadeHandler(cascadeThreshold, loopPriorities, List.of(), () -> {
            for (String agentId : agentRoles.keySet()) {
                graduationState.forceScope(agentId, DecisionScope.STIMULUS_DRIVEN);
            }
        });

        var defaultPolicy = LlmInvocationPolicy.of(java.time.Duration.ofSeconds(5), java.time.Duration.ofSeconds(8), java.time.Duration.ofSeconds(10));
        var triggers      = new LinkedHashMap<String, DegradationTrigger>();
        var heuristics    = new LinkedHashMap<String, ContentSummariser<ObservationEvent, DecisionOutcome>>();
        for (var d : descriptors) {
            triggers.put(d.name(), LatencyDegradationTrigger.builder(defaultPolicy, dp.toLatencyConfig()).build());
            heuristics.put(d.name(), new NoOpHeuristicSummariser<>());
        }

        var runtime = new GraduatedRuntime(cascadeHandler, graduationState);

        DecisionOutcomeExecutor executor = runtime::executeGraduated;
        var                     plan     = new CoordinationPlan(descriptors, executor, pool, triggers, heuristics);
        runtime.setPlan(plan);

        return runtime;
    }

    public static class GraduatedRuntime implements TopologyRuntime {

        private final CascadeHandler   cascadeHandler;
        private final GraduationState  graduationState;
        private       CoordinationPlan plan;

        GraduatedRuntime(CascadeHandler cascadeHandler, GraduationState graduationState) {
            this.cascadeHandler  = cascadeHandler;
            this.graduationState = graduationState;
        }

        void setPlan(CoordinationPlan plan) {this.plan = plan;}

        @Override
        public CoordinationPlan plan() {return plan;}

        public GraduationState graduationState() {return graduationState;}

        @Override
        public void onFeedback(CoordinationFeedback feedback) {
            graduationState.recordFeedback(feedback.agentId(), feedback.signal());
        }

        @Override
        public void onDegradation(DegradedEvent event) {cascadeHandler.onDegradation(event);}

        CompletionStage<CoordinationFeedback> executeGraduated(
                String agentId, DecisionOutcome outcome, TopologyContext ctx) {
            return switch (outcome) {
                case DecisionOutcome.ScopeGated sg -> CompletableFuture.completedFuture(
                        new CoordinationFeedback(agentId, sg, FeedbackSignal.SCOPE_VIOLATION));
                default -> CompletableFuture.completedFuture(
                        new CoordinationFeedback(agentId, outcome, FeedbackSignal.SUCCESS));
            };
        }
    }
}
