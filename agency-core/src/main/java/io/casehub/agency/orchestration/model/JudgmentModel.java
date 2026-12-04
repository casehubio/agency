package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;

public record JudgmentModel(
    TriggerModel trigger,
    CallerModel caller,
    @Nullable String verifierRef,
    @Nullable AgreementModel agreement,
    @Nullable RetryPolicyModel retryPolicy
) {}
