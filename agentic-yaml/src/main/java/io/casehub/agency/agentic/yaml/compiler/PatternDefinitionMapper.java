package io.casehub.agency.agentic.yaml.compiler;

import io.casehub.agency.agentic.yaml.spec.AgentRefSpec;
import io.casehub.agency.agentic.yaml.spec.AggregationSpec;
import io.casehub.agency.agentic.yaml.spec.ActivationSpec;
import io.casehub.agency.agentic.yaml.spec.BranchSpec;
import io.casehub.agency.agentic.yaml.spec.DecompositionSpec;
import io.casehub.agency.agentic.yaml.spec.GovernanceSpec;
import io.casehub.agency.agentic.yaml.spec.JudgmentSpec;
import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import io.casehub.agency.agentic.yaml.spec.RoutingSpec;
import io.casehub.agency.agentic.yaml.spec.TaskNodeSpec;
import io.casehub.agency.agentic.yaml.spec.TerminationSpec;
import io.casehub.agency.orchestration.model.ActivationModel;
import io.casehub.agency.orchestration.model.AgentModel;
import io.casehub.agency.orchestration.model.AggregationModel;
import io.casehub.agency.orchestration.model.AttestationModel;
import io.casehub.agency.orchestration.model.BranchModel;
import io.casehub.agency.orchestration.model.CbrRoutingModel;
import io.casehub.agency.orchestration.model.GovernanceModel;
import io.casehub.agency.orchestration.model.OversightModel;
import io.casehub.agency.orchestration.model.PatternModel;
import io.casehub.agency.orchestration.model.RoutingModel;
import io.casehub.agency.orchestration.model.SharedPatternConfig;
import io.casehub.agency.orchestration.model.TaskNodeModel;
import io.casehub.agency.orchestration.model.TerminationModel;
import io.casehub.agency.orchestration.model.TrustRoutingModel;
import org.jspecify.annotations.Nullable;

import java.util.List;

public class PatternDefinitionMapper {

    private PatternDefinitionMapper() {}

    public static PatternModel map(PatternDefinition definition) {
        var config = buildConfig(definition);
        return switch (definition) {
            case PatternDefinition.Sequence ignored -> new PatternModel.Sequence(config);
            case PatternDefinition.Parallel ignored -> new PatternModel.Parallel(config);
            case PatternDefinition.Voting ignored -> new PatternModel.Voting(config);
            case PatternDefinition.Supervisor ignored -> new PatternModel.Supervisor(config);
            case PatternDefinition.Debate d ->
                new PatternModel.Debate(config, d.maxRounds(), mapAgent(d.judge()));
            case PatternDefinition.Loop l ->
                new PatternModel.Loop(config, l.maxIterations(), mapExitCondition(l.exitCondition()));
            case PatternDefinition.Conditional c ->
                new PatternModel.Conditional(config, mapBranches(c.branches()), null);
            case PatternDefinition.Htn h ->
                new PatternModel.Htn(config, mapTaskNode(h.rootTask()));
            case PatternDefinition.Swarm s ->
                new PatternModel.Swarm(config, null);
        };
    }

    private static SharedPatternConfig buildConfig(PatternDefinition def) {
        return new SharedPatternConfig(
            def.name(),
            def.description(),
            mapRouting(def.routing()),
            mapTerminations(def.termination()),
            mapAggregation(def.aggregation()),
            mapActivation(def.activation()),
            null,
            def.failurePolicy(),
            def.task(),
            def.agents().stream().map(PatternDefinitionMapper::mapAgent).toList(),
            null,
            mapGovernance(def.governance())
        );
    }

    static AgentModel mapAgent(@Nullable AgentRefSpec spec) {
        if (spec == null) return null;
        return switch (spec) {
            case AgentRefSpec.Worker w ->
                new AgentModel.Worker(w.name(), w.description(), w.capabilities(), w.model());
            case AgentRefSpec.Channel c ->
                new AgentModel.Channel(c.name(), c.description(), c.capabilities(), c.model(), c.channelId());
            case AgentRefSpec.Human h ->
                new AgentModel.Human(h.name(), h.description(), h.capabilities(), h.model());
            case AgentRefSpec.External e ->
                new AgentModel.External(e.name(), e.description(), e.capabilities(), e.model());
            case AgentRefSpec.Composed c ->
                new AgentModel.Composed(c.name(), c.description(), c.capabilities(), c.model(),
                    map(c.pattern()));
        };
    }

    private static @Nullable RoutingModel mapRouting(@Nullable RoutingSpec spec) {
        if (spec == null) return null;
        return switch (spec) {
            case RoutingSpec.Sequential ignored -> new RoutingModel.Sequential();
            case RoutingSpec.RoundRobin ignored -> new RoutingModel.RoundRobin();
            case RoutingSpec.FirstMatch fm -> new RoutingModel.FirstMatch(fm.guard());
            case RoutingSpec.SelectAll ignored -> new RoutingModel.SelectAll();
            case RoutingSpec.LlmSelected ignored -> new RoutingModel.LlmSelected(null);
        };
    }

    private static @Nullable TerminationModel mapTerminations(@Nullable List<TerminationSpec> specs) {
        if (specs == null || specs.isEmpty()) return null;
        if (specs.size() == 1) return mapTermination(specs.get(0));
        return new TerminationModel.Composite(
            specs.stream().map(PatternDefinitionMapper::mapTermination).toList());
    }

    private static TerminationModel mapTermination(TerminationSpec spec) {
        return switch (spec) {
            case TerminationSpec.MaxIterations m -> new TerminationModel.MaxIterations(m.iterations());
            case TerminationSpec.GoalReached g -> new TerminationModel.GoalReached(g.when());
            case TerminationSpec.JudgeConvergence jc ->
                new TerminationModel.JudgeConvergence(mapAgent(jc.judge()), jc.maxIterations());
            case TerminationSpec.Convergence c -> new TerminationModel.Convergence(c.threshold());
            case TerminationSpec.Deadline dl -> new TerminationModel.Deadline(dl.timeout());
            case TerminationSpec.AllAgreed a -> new TerminationModel.AllAgreed(a.resolvedStatuses());
            case TerminationSpec.Supervisor s -> new TerminationModel.Supervisor(s.role(), s.signalType());
            case TerminationSpec.Contested c -> new TerminationModel.Contested(c.maxDisputeRounds());
            case TerminationSpec.Accepted ignored -> new TerminationModel.Accepted();
            case TerminationSpec.TerminalOutcome ignored -> new TerminationModel.TerminalOutcome();
            default -> throw new UnsupportedOperationException(
                "Unsupported termination spec: " + spec.getClass().getSimpleName());
        };
    }

    private static @Nullable AggregationModel mapAggregation(@Nullable AggregationSpec spec) {
        if (spec == null) return null;
        return switch (spec) {
            case AggregationSpec.PassThrough ignored -> new AggregationModel.PassThrough();
            case AggregationSpec.CollectAll ignored -> new AggregationModel.CollectAll();
            case AggregationSpec.MajorityVote ignored -> new AggregationModel.MajorityVote();
            case AggregationSpec.Auction a -> new AggregationModel.Auction(a.auctionType());
        };
    }

    private static @Nullable ActivationModel mapActivation(@Nullable ActivationSpec spec) {
        if (spec == null) return null;
        return switch (spec) {
            case ActivationSpec.OnDispatch ignored -> new ActivationModel.OnExplicitDispatch();
            case ActivationSpec.MaxIterationsGuard m -> new ActivationModel.MaxIterationsGuard(m.maxIterations());
        };
    }

    private static @Nullable TerminationModel mapExitCondition(@Nullable String exitCondition) {
        if (exitCondition == null) return null;
        return new TerminationModel.GoalReached(exitCondition);
    }

    private static List<BranchModel> mapBranches(@Nullable List<BranchSpec> branches) {
        if (branches == null) return List.of();
        return branches.stream()
            .map(b -> new BranchModel(b.condition(), mapAgent(b.agent()), b.description()))
            .toList();
    }

    private static @Nullable TaskNodeModel mapTaskNode(@Nullable TaskNodeSpec spec) {
        if (spec == null) return null;
        return switch (spec) {
            case TaskNodeSpec.Primitive p ->
                new TaskNodeModel.Primitive(p.name(), p.description(),
                    p.executor() != null ? AgentModel.worker(p.executor()) : null);
            case TaskNodeSpec.Compound c ->
                new TaskNodeModel.Compound(c.name(), null,
                    c.subtasks().stream().map(PatternDefinitionMapper::mapTaskNode).toList());
        };
    }

    private static @Nullable GovernanceModel mapGovernance(@Nullable GovernanceSpec spec) {
        if (spec == null) return null;
        return new GovernanceModel(
            spec.oversight() != null ? new OversightModel(
                spec.oversight().classifier(), spec.oversight().reversible(),
                spec.oversight().candidateGroups()) : null,
            spec.trustRouting() != null ? new TrustRoutingModel(
                spec.trustRouting().threshold(), spec.trustRouting().minimumObservations(),
                spec.trustRouting().borderlineMargin(), spec.trustRouting().blendFactor()) : null,
            spec.cbrRouting() != null ? new CbrRoutingModel(
                spec.cbrRouting().successWeight(), spec.cbrRouting().gateExpiredWeight(),
                spec.cbrRouting().gateRejectedWeight(), spec.cbrRouting().failureWeight()) : null,
            spec.attestation() != null ? new AttestationModel(
                spec.attestation().observer(), spec.attestation().capabilityTag()) : null
        );
    }
}
