package io.casehub.agency.orchestration.model;

public sealed interface ActivationModel {
    record OnExplicitDispatch() implements ActivationModel {}
    record MaxIterationsGuard(int maxIterations) implements ActivationModel {}
}
