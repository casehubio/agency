package io.casehub.agency.perception.narrative;

import java.util.List;

record NarrativeResponse(
        String explanation,
        List<String> evidenceSources,
        double confidence) {
    NarrativeResponse {
        explanation = explanation != null ? explanation : "";
        evidenceSources = evidenceSources != null ? List.copyOf(evidenceSources) : List.of();
        confidence = Math.max(0.0, Math.min(1.0, confidence));
    }
}
