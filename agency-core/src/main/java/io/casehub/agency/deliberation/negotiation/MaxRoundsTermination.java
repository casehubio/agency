package io.casehub.agency.deliberation.negotiation;

import io.casehub.agency.orchestration.termination.TerminationCondition;
import io.casehub.agency.orchestration.termination.TerminationContext;
import io.casehub.agency.orchestration.termination.TerminationDecision;

public record MaxRoundsTermination(int maxRounds) implements TerminationCondition<NegotiationState> {
    public MaxRoundsTermination {
        if (maxRounds < 1) throw new IllegalArgumentException("maxRounds must be >= 1");
    }

    @Override
    public TerminationDecision evaluate(TerminationContext<NegotiationState> context) {
        NegotiationState state = context.state();
        if (state.round() > maxRounds) {
            return new TerminationDecision.Complete("Max rounds reached (" + maxRounds + ")");
        }
        if (state.round() == maxRounds) {
            Proposal active = state.activeProposal();
            if (active != null) {
                long nonProposerCount = state.parties().stream()
                                             .filter(p -> !p.equals(active.proposer())).count();
                long nonProposerResponses = state.responses().entrySet().stream()
                                                 .filter(e -> !e.getKey().equals(active.proposer())).count();
                if (nonProposerResponses >= nonProposerCount) {
                    return new TerminationDecision.Complete("Max rounds reached (" + maxRounds + ")");
                }
            }
        }
        return TerminationDecision.Continue.INSTANCE;
    }
}
