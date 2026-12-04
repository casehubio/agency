package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;

public record BranchModel(
    String condition,
    AgentModel agent,
    @Nullable String description
) {}
