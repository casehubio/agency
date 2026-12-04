package io.casehub.agency.orchestration.model;

import io.casehub.agency.deliberation.judgment.ExhaustionPolicy;

public record RetryPolicyModel(int maxRetries, ExhaustionPolicy exhaustionPolicy) {}
