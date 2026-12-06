package io.casehub.agency.agentic.yaml.spec;

import com.fasterxml.jackson.annotation.JsonAlias;
public record ExperienceReplaySpec(@JsonAlias("max-traces") int maxTraces, @JsonAlias("min-similarity") double minSimilarity) {

    public ExperienceReplaySpec {
        if (maxTraces < 0) throw new IllegalArgumentException("maxTraces must be >= 0");
        if (minSimilarity < 0.0 || minSimilarity > 1.0)
            throw new IllegalArgumentException("minSimilarity must be in [0.0, 1.0]");
    }

    public ExperienceReplaySpec() {
        this(5, 0.3);
    }
}
