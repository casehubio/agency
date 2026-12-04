package io.casehub.agency.orchestration.model;

public sealed interface DecisionScopeModel {
    record Reactive() implements DecisionScopeModel {}
    record TaskAdaptation() implements DecisionScopeModel {}
    record FullAutonomy() implements DecisionScopeModel {}
}
