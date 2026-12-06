package io.casehub.agency.agentic.yaml.spec;

public record SttSpec(String type,
                      @com.fasterxml.jackson.annotation.JsonProperty("endpointDetection")
                      @com.fasterxml.jackson.annotation.JsonAlias("endpoint-detection")
                      @org.jspecify.annotations.Nullable EndpointDetectionSpec endpointDetection,
                      @com.fasterxml.jackson.annotation.JsonProperty("interrupt")
                      @org.jspecify.annotations.Nullable InterruptSpec interrupt) {

    // With more than one public constructor Quarkus needs to be told which one rebuilds the record
    // when AvatarRecorder replays an AvatarDefinition; without this the application build fails.
    @io.quarkus.runtime.annotations.RecordableConstructor
    public SttSpec {
        java.util.Objects.requireNonNull(type, "type");
    }

    public SttSpec(String type) {
        this(type, null, null);
    }

    public SttSpec(String type, @org.jspecify.annotations.Nullable EndpointDetectionSpec endpointDetection) {
        this(type, endpointDetection, null);
    }
}
