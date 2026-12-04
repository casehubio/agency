package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;

public record GovernanceModel(
    @Nullable OversightModel oversight,
    @Nullable TrustRoutingModel trustRouting,
    @Nullable CbrRoutingModel cbrRouting,
    @Nullable AttestationModel attestation
) {}
