package io.casehub.agency.deliberation.negotiation;

import io.casehub.agency.orchestration.termination.TerminationCondition;
import io.casehub.agency.orchestration.termination.TerminationContext;
import io.casehub.agency.orchestration.termination.TerminationDecision;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public record DeadlineTermination(Instant deadline, Clock clock) implements TerminationCondition<NegotiationState> {

    public DeadlineTermination(Instant deadline) {
        this(deadline, Clock.systemUTC());
    }

    public DeadlineTermination {
        Objects.requireNonNull(deadline);
        Objects.requireNonNull(clock);
    }

    @Override
    public TerminationDecision evaluate(TerminationContext<NegotiationState> context) {
        if (clock.instant().isAfter(deadline)) {
            return new TerminationDecision.Complete("Deadline exceeded");
        }
        return TerminationDecision.Continue.INSTANCE;
    }
}
