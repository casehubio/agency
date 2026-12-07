package io.casehub.agency.deliberation.judgment.protocol;

import io.casehub.qhorus.api.message.MessageType;
import io.casehub.qhorus.api.message.MessageView;
import io.casehub.qhorus.api.spi.ChannelProjection;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class JudgmentProjection implements ChannelProjection<JudgmentState> {

    private final Set<String> reviewers;
    private final JudgmentAgreementPolicy agreementPolicy;

    public JudgmentProjection(Set<String> reviewers) {
        this(reviewers, new UnanimousJudgmentAgreement());
    }

    public JudgmentProjection(Set<String> reviewers, JudgmentAgreementPolicy agreementPolicy) {
        this.reviewers = Set.copyOf(reviewers);
        this.agreementPolicy = Objects.requireNonNull(agreementPolicy);
    }

    @Override
    public JudgmentState identity() {
        return new JudgmentState(reviewers, Map.of(), JudgmentOutcome.PENDING, null);
    }

    @Override
    public JudgmentState apply(JudgmentState state, MessageView message) {
        if (state.outcome().isTerminal()) return state;

        MessageType type = message.type();
        String sender = message.sender();

        if (type == MessageType.DONE && reviewers.contains(sender)) {
            JudgmentState updated = JudgmentFold.submitVerdict(state,
                    new JudgmentVerdict(sender, JudgmentVerdict.Decision.APPROVE,
                            null, message.createdAt()));
            return evaluateAgreement(updated);
        }

        if (type == MessageType.DECLINE && reviewers.contains(sender)) {
            JudgmentState updated = JudgmentFold.submitVerdict(state,
                    new JudgmentVerdict(sender, JudgmentVerdict.Decision.REJECT,
                            message.content(), message.createdAt()));
            return evaluateAgreement(updated);
        }

        if (state.subject() == null && message.content() != null
                && !reviewers.contains(sender)) {
            return new JudgmentState(state.reviewers(), state.verdicts(),
                    state.outcome(), message.content());
        }

        return state;
    }

    private JudgmentState evaluateAgreement(JudgmentState state) {
        if (!state.hasAllReviewed()) return state;
        if (agreementPolicy.isAgreed(state)) {
            return JudgmentFold.approve(state);
        }
        return JudgmentFold.reject(state);
    }
}
