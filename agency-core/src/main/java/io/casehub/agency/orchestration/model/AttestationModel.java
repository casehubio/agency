package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;

public record AttestationModel(
    String observer,
    @Nullable String capabilityTag
) {}
