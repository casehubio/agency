package io.casehub.agency.speech.ws;

public final class TurnCancelledException extends RuntimeException {
    public TurnCancelledException() {
        super("Turn was cancelled");
    }
}
