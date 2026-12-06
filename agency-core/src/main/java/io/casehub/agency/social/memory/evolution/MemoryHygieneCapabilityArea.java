package io.casehub.agency.social.memory.evolution;

import io.casehub.api.model.stigmergy.CapabilityAreaAssessment;
import io.casehub.api.model.stigmergy.CapabilityAreaAssessment.LandscapePosition;
import io.casehub.api.spi.improvement.CapabilityArea;

import java.time.Instant;
import java.util.UUID;

public class MemoryHygieneCapabilityArea implements CapabilityArea {

    private static final double COST_ESTIMATE = 0.2;
    private static final double NEUTRAL_SCORE = 0.5;
    private static final int DEFAULT_MIN_SAMPLE_SIZE = 20;

    private final MemoryHygieneOutcomeProvider outcomeProvider;
    private final int minSampleSize;

    public MemoryHygieneCapabilityArea(MemoryHygieneOutcomeProvider outcomeProvider) {
        this(outcomeProvider, DEFAULT_MIN_SAMPLE_SIZE);
    }

    public MemoryHygieneCapabilityArea(MemoryHygieneOutcomeProvider outcomeProvider,
                                        int minSampleSize) {
        this.outcomeProvider = outcomeProvider;
        this.minSampleSize = minSampleSize;
    }

    @Override
    public String id() {
        return "memory-hygiene";
    }

    @Override
    public String name() {
        return "Memory Hygiene";
    }

    @Override
    public String description() {
        return "Agent memory retention, consolidation, and integrity";
    }

    @Override
    public CapabilityAreaAssessment assess(UUID caseId, String tenancyId) {
        var outcome = outcomeProvider.outcomes(tenancyId);
        if (outcome.sampleSize() < minSampleSize) {
            return new CapabilityAreaAssessment(
                    id(), NEUTRAL_SCORE, LandscapePosition.AT_PARITY,
                    1.0 - NEUTRAL_SCORE, COST_ESTIMATE,
                    (1.0 - NEUTRAL_SCORE) / COST_ESTIMATE, Instant.now());
        }
        double healthScore = MemoryHygieneProposalSource.computeQuality(outcome);
        double impact      = 1.0 - healthScore;
        double roi         = impact / COST_ESTIMATE;

        return new CapabilityAreaAssessment(
                id(), healthScore, mapPosition(healthScore),
                impact, COST_ESTIMATE, roi, Instant.now());
    }

    private static LandscapePosition mapPosition(double healthScore) {
        if (healthScore >= 0.8) return LandscapePosition.AHEAD;
        if (healthScore >= 0.6) return LandscapePosition.AT_PARITY;
        if (healthScore >= 0.3) return LandscapePosition.BEHIND;
        return LandscapePosition.ABSENT;
    }
}
