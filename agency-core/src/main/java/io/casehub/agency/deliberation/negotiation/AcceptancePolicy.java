package io.casehub.agency.deliberation.negotiation;

public interface AcceptancePolicy {
    boolean isAccepted(NegotiationState state);

    default boolean isImpossible(NegotiationState state) {
        return false;
    }
}
