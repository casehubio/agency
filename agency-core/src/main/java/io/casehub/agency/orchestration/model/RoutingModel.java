package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;

public sealed interface RoutingModel {
    record Sequential() implements RoutingModel {}
    record RoundRobin() implements RoutingModel {}
    record FirstMatch(@Nullable String guard) implements RoutingModel {}
    record SelectAll() implements RoutingModel {}
    record LlmSelected(@Nullable String stateRendererRef) implements RoutingModel {}
}
