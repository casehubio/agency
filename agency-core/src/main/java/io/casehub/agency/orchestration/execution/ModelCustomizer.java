package io.casehub.agency.orchestration.execution;

@FunctionalInterface
public interface ModelCustomizer<T> {
    ExecutionModel<T> customize(ExecutionModel<T> model);
}
