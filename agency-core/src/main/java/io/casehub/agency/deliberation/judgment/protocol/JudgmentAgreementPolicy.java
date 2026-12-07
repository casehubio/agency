package io.casehub.agency.deliberation.judgment.protocol;

@FunctionalInterface
public interface JudgmentAgreementPolicy {
    boolean isAgreed(JudgmentState state);
}
