package io.casehub.agency.orchestration.model;

public record InvocationPolicyModel(
    int maxCalls,
    long maxTokens,
    double reserveFraction,
    int maxCallsPerAgent,
    long maxTokensPerAgent
) {}
