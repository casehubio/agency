package io.casehub.agency.speech.ws;

import io.casehub.connectors.voice.spi.EndpointAction;
import io.casehub.connectors.voice.spi.EndpointDetectionPolicy;
import io.casehub.connectors.voice.spi.RecognitionStream;

final class SilenceEndpointPolicy implements EndpointDetectionPolicy {
    private final int silenceThresholdMs;
    private final int minSpeechMs;
    private long speechStartMs = -1;
    private long silenceStartMs = -1;

    SilenceEndpointPolicy(int silenceThresholdMs, int minSpeechMs) {
        this.silenceThresholdMs = silenceThresholdMs;
        this.minSpeechMs = minSpeechMs;
    }

    @Override
    public EndpointAction evaluate(RecognitionStream stream, String currentPartial) {
        if (currentPartial != null && !currentPartial.isBlank()) {
            if (speechStartMs < 0) speechStartMs = System.currentTimeMillis();
            silenceStartMs = -1;
            return EndpointAction.CONTINUE;
        }
        if (speechStartMs < 0) return EndpointAction.CONTINUE;
        long speechDuration = System.currentTimeMillis() - speechStartMs;
        if (speechDuration < minSpeechMs) return EndpointAction.CONTINUE;
        if (silenceStartMs < 0) {
            silenceStartMs = System.currentTimeMillis();
            return EndpointAction.CONTINUE;
        }
        long silenceDuration = System.currentTimeMillis() - silenceStartMs;
        if (silenceDuration < silenceThresholdMs) return EndpointAction.CONTINUE;
        speechStartMs = -1;
        silenceStartMs = -1;
        return EndpointAction.ENDPOINT_DETECTED;
    }
}
