package io.casehub.agency.deliberation.normative;

import java.util.List;
import java.util.Objects;

public record EscalationResolution<T>(T escalationDecision) implements ConflictResolutionStrategy<T> {
    public EscalationResolution {
        Objects.requireNonNull(escalationDecision);
    }

    @Override
    public NormResolution<T> resolve(List<NormDecision<T>> conflicting) {
        if (conflicting.isEmpty()) {
            throw new IllegalArgumentException("Cannot resolve empty decision list");
        }
        if (conflicting.size() == 1) {
            return new NormResolution<>(conflicting.get(0), List.of(),
                                        "Single decision — no conflict", ResolutionMethod.PRIORITY);
        }
        var escalation = new NormDecision<>("escalation", escalationDecision, 0,
                                            NormSpecificity.UNIVERSAL, java.time.Instant.now());
        return new NormResolution<>(escalation, List.copyOf(conflicting),
                                    "Conflict detected — escalating (" + conflicting.size() + " conflicting norms)",
                                    ResolutionMethod.ESCALATION);
    }
}
