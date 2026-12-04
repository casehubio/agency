package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;
import java.util.List;
import java.util.Map;

public sealed interface TopologyModel {
    record Swarm(@Nullable String authority) implements TopologyModel {}

    record Hive(@Nullable String authority, @Nullable List<String> roles,
                @Nullable String orchestration,
                @Nullable Map<String, RolePolicyModel> policy) implements TopologyModel {}

    record Mesh(@Nullable String authority) implements TopologyModel {}

    record Many() implements TopologyModel {}

    record MultiSwarm(@Nullable String authority,
                      Map<String, TopologyModel> swarms,
                      @Nullable MultiSwarmCoordinationModel coordination) implements TopologyModel {}

    record Distributed(@Nullable String authority,
                       @Nullable Map<String, SwarmAgentModel> agents,
                       @Nullable Double convergenceThreshold,
                       @Nullable BudgetModel budget) implements TopologyModel {}

    record RolePolicyModel(
        @Nullable List<String> obligations,
        @Nullable List<String> permissions,
        @Nullable Integer minAgents,
        @Nullable Integer maxAgents,
        @Nullable String vocabulary,
        @Nullable List<String> incompatibleWith
    ) {}

    record MultiSwarmCoordinationModel(
        @Nullable Double relevanceThreshold,
        @Nullable Double escalationThreshold,
        @Nullable Double convergenceThreshold
    ) {}

    record SwarmAgentModel(String role, @Nullable List<String> capabilities,
                           @Nullable String model) {}

    record BudgetModel(@Nullable Integer maxTokensPerTick,
                       @Nullable Integer maxConcurrentCalls) {}
}
