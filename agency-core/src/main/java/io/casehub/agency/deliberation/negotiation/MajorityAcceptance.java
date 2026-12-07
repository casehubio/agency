package io.casehub.agency.deliberation.negotiation;

public record MajorityAcceptance() implements AcceptancePolicy {
    @Override
    public boolean isAccepted(NegotiationState state) {
        Proposal active = state.activeProposal();
        if (active == null) return false;
        long nonProposerCount = state.parties().stream()
                .filter(p -> !p.equals(active.proposer())).count();
        if (nonProposerCount == 0) return false;
        // The proposer's own accept carries no weight: the quorum is over the other parties.
        long acceptedCount = state.responses().entrySet().stream()
                .filter(e -> !e.getKey().equals(active.proposer()))
                .filter(e -> e.getValue().decision() == PartyDecision.ACCEPTED).count();
        return acceptedCount > nonProposerCount / 2;
    }

    @Override
    public boolean isImpossible(NegotiationState state) {
        Proposal active = state.activeProposal();
        if (active == null) {return false;}
        long nonProposerCount = state.parties().stream()
                                     .filter(p -> !p.equals(active.proposer())).count();
        if (nonProposerCount == 0) {return false;}
        long respondedNonProposer = state.responses().entrySet().stream()
                                         .filter(e -> !e.getKey().equals(active.proposer())).count();
        long unresponded = nonProposerCount - respondedNonProposer;
        long acceptedCount = state.responses().entrySet().stream()
                                  .filter(e -> !e.getKey().equals(active.proposer()))
                                  .filter(e -> e.getValue().decision() == PartyDecision.ACCEPTED).count();
        return acceptedCount + unresponded <= nonProposerCount / 2;
    }

}
