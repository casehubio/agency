package io.casehub.agency.deliberation.negotiation;

public record ThresholdAcceptance(int minAcceptances) implements AcceptancePolicy {
    public ThresholdAcceptance {
        if (minAcceptances < 1) throw new IllegalArgumentException("minAcceptances must be >= 1");
    }

    @Override
    public boolean isAccepted(NegotiationState state) {
        Proposal active = state.activeProposal();
        if (active == null) return false;
        // The proposer's own accept carries no weight: the threshold is over the other parties.
        long acceptedCount = state.responses().entrySet().stream()
                .filter(e -> !e.getKey().equals(active.proposer()))
                .filter(e -> e.getValue().decision() == PartyDecision.ACCEPTED).count();
        return acceptedCount >= minAcceptances;
    }

    @Override
    public boolean isImpossible(NegotiationState state) {
        Proposal active = state.activeProposal();
        if (active == null) {return false;}
        long nonProposerCount = state.parties().stream()
                                     .filter(p -> !p.equals(active.proposer())).count();
        long acceptedCount = state.responses().entrySet().stream()
                                  .filter(e -> !e.getKey().equals(active.proposer()))
                                  .filter(e -> e.getValue().decision() == PartyDecision.ACCEPTED).count();
        long respondedNonProposer = state.responses().entrySet().stream()
                                         .filter(e -> !e.getKey().equals(active.proposer())).count();
        long unresponded = nonProposerCount - respondedNonProposer;
        return acceptedCount + unresponded < minAcceptances;
    }

}
