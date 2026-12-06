package io.casehub.agency.agentic.yaml.spec;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

public record EndpointDetectionSpec(boolean enabled,
                                    @JsonProperty("silenceThresholdMs") @JsonAlias("silence-threshold-ms")
                                    @Nullable Integer silenceThresholdMs,
                                    @JsonProperty("minSpeechMs") @JsonAlias("min-speech-ms")
                                    @Nullable Integer minSpeechMs) {

    // With more than one public constructor Quarkus needs to be told which one rebuilds the record
    // when AvatarRecorder replays an AvatarDefinition; without this the application build fails.
    @io.quarkus.runtime.annotations.RecordableConstructor
    @JsonCreator
    public EndpointDetectionSpec(@JsonProperty("enabled") boolean enabled,
                                 @JsonProperty("silenceThresholdMs") @JsonAlias("silence-threshold-ms")
                                 @Nullable Integer silenceThresholdMs,
                                 @JsonProperty("minSpeechMs") @JsonAlias("min-speech-ms")
                                 @Nullable Integer minSpeechMs) {
        if (silenceThresholdMs != null && silenceThresholdMs <= 0) {
            throw new IllegalArgumentException("silenceThresholdMs must be positive: " + silenceThresholdMs);
        }
        if (minSpeechMs != null && minSpeechMs <= 0) {
            throw new IllegalArgumentException("minSpeechMs must be positive: " + minSpeechMs);
        }
        this.enabled = enabled;
        this.silenceThresholdMs = silenceThresholdMs;
        this.minSpeechMs = minSpeechMs;
    }

    public EndpointDetectionSpec(boolean enabled, @Nullable Integer silenceThresholdMs) {
        this(enabled, silenceThresholdMs, null);
    }
}
