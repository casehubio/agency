package io.casehub.agency.orchestration.model;

public sealed interface TriggerModel {
    record AlwaysYield() implements TriggerModel {}
    record NeverYield() implements TriggerModel {}
    record IterationBased(int every) implements TriggerModel {}
    record ConfidenceThreshold(double threshold, String extractor) implements TriggerModel {}
}
