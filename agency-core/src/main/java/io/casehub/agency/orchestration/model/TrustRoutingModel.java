package io.casehub.agency.orchestration.model;

public record TrustRoutingModel(
    double threshold,
    int minimumObservations,
    double borderlineMargin,
    double blendFactor
) {}
