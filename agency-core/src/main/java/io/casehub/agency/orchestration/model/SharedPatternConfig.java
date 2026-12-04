package io.casehub.agency.orchestration.model;

import io.casehub.agency.core.FailurePolicy;
import org.jspecify.annotations.Nullable;
import java.util.List;

public record SharedPatternConfig(
    @Nullable String name,
    @Nullable String description,
    @Nullable RoutingModel routing,
    @Nullable TerminationModel termination,
    @Nullable AggregationModel aggregation,
    @Nullable ActivationModel activation,
    @Nullable DecompositionModel decomposition,
    @Nullable FailurePolicy failurePolicy,
    @Nullable String task,
    List<AgentModel> agents,
    @Nullable JudgmentModel judgment,
    @Nullable GovernanceModel governance
) {
    public SharedPatternConfig {
        agents = List.copyOf(agents);
    }
}
