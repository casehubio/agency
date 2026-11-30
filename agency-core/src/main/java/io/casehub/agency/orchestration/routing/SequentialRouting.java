package io.casehub.agency.orchestration.routing;

import java.util.List;

public class SequentialRouting<T> implements RoutingStrategy<T> {

    @Override
    public RoutingDecision route(RoutingContext<T> context) {
        var candidates = context.candidates();
        if (candidates.isEmpty()) {
            return new RoutingDecision.Unresolvable("No candidates available");
        }
        int i = context.iteration();
        if (i < candidates.size()) {
            return new RoutingDecision.Selected(List.of(candidates.get(i).ref()));
        }
        return new RoutingDecision.Unresolvable("Sequence complete");
    }
}
