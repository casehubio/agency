package io.casehub.agency.orchestration.routing;

import io.casehub.agency.core.RoutingCandidate;

import java.util.List;

public record RoutingContext<T>(
        String task,
        List<RoutingCandidate> candidates,
        T state,
        int iteration
) {
    public RoutingContext {candidates = List.copyOf(candidates);}

    public RoutingContext(String task, List<RoutingCandidate> candidates, T state) {
        this(task, candidates, state, 0);
    }
}
