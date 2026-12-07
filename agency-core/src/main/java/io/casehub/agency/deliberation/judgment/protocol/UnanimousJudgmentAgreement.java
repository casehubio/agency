package io.casehub.agency.deliberation.judgment.protocol;

public record UnanimousJudgmentAgreement() implements JudgmentAgreementPolicy {
    @Override
    public boolean isAgreed(JudgmentState state) {
        if (!state.hasAllReviewed()) return false;
        return state.approvalCount() == state.reviewers().size();
    }
}
