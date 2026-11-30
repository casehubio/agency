package io.casehub.agency.orchestration.routing;

import java.util.List;

public class RoundRobinRouting<T> implements RoutingStrategy<T> {

    @Override
    public RoutingDecision route(RoutingContext<T> context) {
        var candidates = context.candidates();
        if (candidates.isEmpty()) {
            return new RoutingDecision.Unresolvable("No candidates available");
        }
        int actual = context.iteration() % candidates.size();
        return new RoutingDecision.Selected(List.of(candidates.get(actual).ref()));
    }
}
