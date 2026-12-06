package io.casehub.agency.agentic.yaml.spec;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonSubTypes.Type;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeInfo.Id;
import io.casehub.agency.core.FailurePolicy;
import org.jspecify.annotations.Nullable;

import java.util.List;

@JsonTypeInfo(use = Id.NAME, property = "type")
@JsonSubTypes({
        @Type(value = io.casehub.agency.agentic.yaml.spec.PatternDefinition.Supervisor.class, name = "supervisor"),
        @Type(value = io.casehub.agency.agentic.yaml.spec.PatternDefinition.Debate.class, name = "debate"),
        @Type(value = io.casehub.agency.agentic.yaml.spec.PatternDefinition.Loop.class, name = "loop"),
        @Type(value = io.casehub.agency.agentic.yaml.spec.PatternDefinition.Parallel.class, name = "parallel"),
        @Type(value = io.casehub.agency.agentic.yaml.spec.PatternDefinition.Voting.class, name = "voting"),
        @Type(value = io.casehub.agency.agentic.yaml.spec.PatternDefinition.Conditional.class, name = "conditional"),
        @Type(value = io.casehub.agency.agentic.yaml.spec.PatternDefinition.Sequence.class, name = "sequence"),
        @Type(value = io.casehub.agency.agentic.yaml.spec.PatternDefinition.Htn.class, name = "htn"),
        @Type(value = io.casehub.agency.agentic.yaml.spec.PatternDefinition.Swarm.class, name = "swarm")
})
public sealed interface PatternDefinition {

    @Nullable String name();
    @Nullable String description();
    @Nullable RoutingSpec routing();
    @Nullable List<TerminationSpec> termination();
    @Nullable AggregationSpec aggregation();
    @Nullable ActivationSpec activation();
    @Nullable DecompositionSpec decomposition();
    @Nullable FailurePolicy failurePolicy();
    @Nullable String task();
    List<AgentRefSpec> agents();
    @Nullable JudgmentSpec judgment();
    @Nullable GovernanceSpec governance();

    record Supervisor(
            @Nullable String name,
            @Nullable String description,
            @Nullable RoutingSpec routing,
            @Nullable List<TerminationSpec> termination,
            @Nullable AggregationSpec aggregation,
            @Nullable ActivationSpec activation,
            @Nullable DecompositionSpec decomposition,
            @JsonAlias("failure-policy") @Nullable FailurePolicy failurePolicy,
            @Nullable String task,
            List<AgentRefSpec> agents,
            @Nullable JudgmentSpec judgment,
            @Nullable GovernanceSpec governance
    ) implements io.casehub.agency.agentic.yaml.spec.PatternDefinition {}

    record Debate(
            @Nullable String name,
            @Nullable String description,
            @Nullable RoutingSpec routing,
            @Nullable List<TerminationSpec> termination,
            @Nullable AggregationSpec aggregation,
            @Nullable ActivationSpec activation,
            @Nullable DecompositionSpec decomposition,
            @JsonAlias("failure-policy") @Nullable FailurePolicy failurePolicy,
            @Nullable String task,
            List<AgentRefSpec> agents,
            @Nullable JudgmentSpec judgment,
            @Nullable GovernanceSpec governance,
            @Nullable AgentRefSpec judge,
            @JsonAlias("max-rounds") int maxRounds
    ) implements io.casehub.agency.agentic.yaml.spec.PatternDefinition {}

    record Loop(
            @Nullable String name,
            @Nullable String description,
            @Nullable RoutingSpec routing,
            @Nullable List<TerminationSpec> termination,
            @Nullable AggregationSpec aggregation,
            @Nullable ActivationSpec activation,
            @Nullable DecompositionSpec decomposition,
            @JsonAlias("failure-policy") @Nullable FailurePolicy failurePolicy,
            @Nullable String task,
            List<AgentRefSpec> agents,
            @Nullable JudgmentSpec judgment,
            @Nullable GovernanceSpec governance,
            @JsonAlias("max-iterations") int maxIterations,
            @JsonAlias("exit-condition") @Nullable String exitCondition
    ) implements io.casehub.agency.agentic.yaml.spec.PatternDefinition {}

    record Parallel(
            @Nullable String name,
            @Nullable String description,
            @Nullable RoutingSpec routing,
            @Nullable List<TerminationSpec> termination,
            @Nullable AggregationSpec aggregation,
            @Nullable ActivationSpec activation,
            @Nullable DecompositionSpec decomposition,
            @JsonAlias("failure-policy") @Nullable FailurePolicy failurePolicy,
            @Nullable String task,
            List<AgentRefSpec> agents,
            @Nullable JudgmentSpec judgment,
            @Nullable GovernanceSpec governance
    ) implements io.casehub.agency.agentic.yaml.spec.PatternDefinition {}

    record Voting(
            @Nullable String name,
            @Nullable String description,
            @Nullable RoutingSpec routing,
            @Nullable List<TerminationSpec> termination,
            @Nullable AggregationSpec aggregation,
            @Nullable ActivationSpec activation,
            @Nullable DecompositionSpec decomposition,
            @JsonAlias("failure-policy") @Nullable FailurePolicy failurePolicy,
            @Nullable String task,
            List<AgentRefSpec> agents,
            @Nullable JudgmentSpec judgment,
            @Nullable GovernanceSpec governance
    ) implements io.casehub.agency.agentic.yaml.spec.PatternDefinition {}

    record Conditional(
            @Nullable String name,
            @Nullable String description,
            @Nullable RoutingSpec routing,
            @Nullable List<TerminationSpec> termination,
            @Nullable AggregationSpec aggregation,
            @Nullable ActivationSpec activation,
            @Nullable DecompositionSpec decomposition,
            @JsonAlias("failure-policy") @Nullable FailurePolicy failurePolicy,
            @Nullable String task,
            List<AgentRefSpec> agents,
            @Nullable JudgmentSpec judgment,
            @Nullable GovernanceSpec governance,
            List<BranchSpec> branches
    ) implements io.casehub.agency.agentic.yaml.spec.PatternDefinition {}

    record Sequence(
            @Nullable String name,
            @Nullable String description,
            @Nullable RoutingSpec routing,
            @Nullable List<TerminationSpec> termination,
            @Nullable AggregationSpec aggregation,
            @Nullable ActivationSpec activation,
            @Nullable DecompositionSpec decomposition,
            @JsonAlias("failure-policy") @Nullable FailurePolicy failurePolicy,
            @Nullable String task,
            List<AgentRefSpec> agents,
            @Nullable JudgmentSpec judgment,
            @Nullable GovernanceSpec governance
    ) implements io.casehub.agency.agentic.yaml.spec.PatternDefinition {}

    record Htn(
            @Nullable String name,
            @Nullable String description,
            @Nullable RoutingSpec routing,
            @Nullable List<TerminationSpec> termination,
            @Nullable AggregationSpec aggregation,
            @Nullable ActivationSpec activation,
            @Nullable DecompositionSpec decomposition,
            @JsonAlias("failure-policy") @Nullable FailurePolicy failurePolicy,
            @Nullable String task,
            List<AgentRefSpec> agents,
            @Nullable JudgmentSpec judgment,
            @Nullable GovernanceSpec governance,
            @JsonAlias("root-task") TaskNodeSpec rootTask
    ) implements io.casehub.agency.agentic.yaml.spec.PatternDefinition {}

    record Swarm(
            @Nullable String name,
            @Nullable String description,
            @Nullable RoutingSpec routing,
            @Nullable List<TerminationSpec> termination,
            @Nullable AggregationSpec aggregation,
            @Nullable ActivationSpec activation,
            @Nullable DecompositionSpec decomposition,
            @JsonAlias("failure-policy") @Nullable FailurePolicy failurePolicy,
            @Nullable String task,
            List<AgentRefSpec> agents,
            @Nullable JudgmentSpec judgment,
            @Nullable GovernanceSpec governance,
            @Nullable ExperienceReplaySpec experience,
            @JsonAlias("coordination-model") @Nullable String coordinationModel,
            @JsonAlias("invocation-policy") @Nullable SwarmInvocationPolicySpec invocationPolicy,
            @JsonAlias("pre-filter-threshold") int preFilterThreshold,
            @Nullable TopologySpec topology,
            @Nullable DecisionScopeSpec scope,
            @Nullable CommunicationModeSpec communication
    ) implements io.casehub.agency.agentic.yaml.spec.PatternDefinition {
        public Swarm {if (agents == null) {agents = List.of();}}
    }

}
