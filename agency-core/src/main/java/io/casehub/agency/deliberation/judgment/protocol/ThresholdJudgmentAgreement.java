package io.casehub.agency.deliberation.judgment.protocol;

public record ThresholdJudgmentAgreement(int minApprovals) implements JudgmentAgreementPolicy {
    public ThresholdJudgmentAgreement {
        if (minApprovals < 1) throw new IllegalArgumentException("minApprovals must be >= 1");
    }

    @Override
    public boolean isAgreed(JudgmentState state) {
        if (!state.hasAllReviewed()) return false;
        return state.approvalCount() >= minApprovals;
    }
}
