package io.casehub.agency.orchestration.model;

public record CbrRoutingModel(
    double successWeight,
    double gateExpiredWeight,
    double gateRejectedWeight,
    double failureWeight
) {}
