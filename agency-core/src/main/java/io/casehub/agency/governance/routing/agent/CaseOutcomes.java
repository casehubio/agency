package io.casehub.agency.governance.routing.agent;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Shared lookup of case-level outcome weights for the routing signal providers. */
final class CaseOutcomes {

    private CaseOutcomes() {}

    /**
     * The weight of a case outcome, or 0.0 when the experience recorded no outcome or the
     * outcome has no configured weight. Null-safe: weight maps are typically immutable
     * {@code Map.of(...)} instances, which reject a null key.
     */
    static double weightOf(Map<String, Double> weights, @Nullable String outcome) {
        if (outcome == null) {
            return 0.0;
        }
        return weights.getOrDefault(outcome, 0.0);
    }
}
