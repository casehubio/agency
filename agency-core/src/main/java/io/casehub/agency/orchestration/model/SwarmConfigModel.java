package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;

public record SwarmConfigModel(
    @Nullable String coordinationModel,
    @Nullable DecisionScopeModel scope,
    @Nullable CommunicationModeModel communication,
    @Nullable TopologyModel topology,
    @Nullable InvocationPolicyModel invocationPolicy,
    @Nullable ExperienceReplayModel experienceReplay,
    double preFilterThreshold
) {}
