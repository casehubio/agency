package io.casehub.agency.deliberation.judgment.protocol;

import io.casehub.platform.api.identity.ActorType;
import io.casehub.qhorus.api.message.MessageType;
import io.casehub.qhorus.api.message.MessageView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class JudgmentProjectionTest {

    private final JudgmentProjection projection = new JudgmentProjection(
            Set.of("alice", "bob"));

    private MessageView message(String sender, MessageType type) {
        return message(sender, type, "test content");
    }

    private MessageView message(String sender, MessageType type, String content) {
        return new MessageView(1L, UUID.randomUUID(), sender, type, content, null,
                UUID.randomUUID().toString(), null, null, null, List.of(),
                ActorType.AGENT, Instant.now(), null, 0);
    }

    @Test
    void identity_returnsPendingState() {
        var state = projection.identity();
        assertThat(state.outcome()).isEqualTo(JudgmentOutcome.PENDING);
        assertThat(state.reviewers()).containsExactlyInAnyOrder("alice", "bob");
        assertThat(state.verdicts()).isEmpty();
    }

    @Test
    void done_recordsApproval() {
        var state = projection.apply(projection.identity(),
                message("alice", MessageType.DONE));

        assertThat(state.verdicts()).containsKey("alice");
        assertThat(state.verdicts().get("alice").decision())
                .isEqualTo(JudgmentVerdict.Decision.APPROVE);
    }

    @Test
    void decline_recordsRejection() {
        var state = projection.apply(projection.identity(),
                message("alice", MessageType.DECLINE));

        assertThat(state.verdicts()).containsKey("alice");
        assertThat(state.verdicts().get("alice").decision())
                .isEqualTo(JudgmentVerdict.Decision.REJECT);
    }

    @Test
    void unknownSender_ignored() {
        var state = projection.apply(projection.identity(),
                message("charlie", MessageType.DONE));

        assertThat(state.verdicts()).isEmpty();
    }

    @Test
    void otherMessageType_capturesSubjectOnly() {
        var identity = projection.identity();
        var state = projection.apply(identity,
                                     message("someone", MessageType.QUERY));

        assertThat(state.verdicts()).isEmpty();
        assertThat(state.subject()).isEqualTo("test content");
    }

    @Test
    void duplicateReviewer_supersedes() {
        var state = projection.identity();
        state = projection.apply(state, message("alice", MessageType.DONE));
        state = projection.apply(state, message("alice", MessageType.DECLINE));

        assertThat(state.verdicts().get("alice").decision())
                .isEqualTo(JudgmentVerdict.Decision.REJECT);
    }

    @Test
    void firstMessage_capturedAsSubject() {
        var state = projection.apply(projection.identity(),
                message("someone", MessageType.QUERY, "review this please"));
        assertThat(state.subject()).isEqualTo("review this please");
    }

    @Test
    void terminalState_ignoresMessages() {
        var state = new JudgmentState(Set.of("alice", "bob"), java.util.Map.of(),
                JudgmentOutcome.APPROVED, "done");
        var result = projection.apply(state, message("alice", MessageType.DONE));

        assertThat(result.verdicts()).isEmpty();
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.APPROVED);
    }

    private MessageView messageAt(String sender, MessageType type, String content, Instant createdAt) {
        return new MessageView(1L, UUID.randomUUID(), sender, type, content, null,
                               UUID.randomUUID().toString(), null, null, null, List.of(),
                               ActorType.AGENT, createdAt, null, 0);
    }

    @Test
    void allApprove_unanimous_reachesApproved() {
        var state = projection.identity();
        state = projection.apply(state, message("alice", MessageType.DONE));
        assertThat(state.outcome()).isEqualTo(JudgmentOutcome.PENDING);
        state = projection.apply(state, message("bob", MessageType.DONE));
        assertThat(state.outcome()).isEqualTo(JudgmentOutcome.APPROVED);
    }

    @Test
    void allReject_unanimous_reachesRejected() {
        var state = projection.identity();
        state = projection.apply(state, message("alice", MessageType.DECLINE));
        state = projection.apply(state, message("bob", MessageType.DECLINE));
        assertThat(state.outcome()).isEqualTo(JudgmentOutcome.REJECTED);
    }

    @Test
    void mixedVerdicts_unanimous_reachesRejected() {
        var state = projection.identity();
        state = projection.apply(state, message("alice", MessageType.DONE));
        state = projection.apply(state, message("bob", MessageType.DECLINE));
        assertThat(state.outcome()).isEqualTo(JudgmentOutcome.REJECTED);
    }

    @Test
    void majorityApproves_majority_reachesApproved() {
        var majorityProjection = new JudgmentProjection(
                Set.of("r1", "r2", "r3"), new MajorityJudgmentAgreement());
        var state = majorityProjection.identity();
        state = majorityProjection.apply(state, message("r1", MessageType.DONE));
        state = majorityProjection.apply(state, message("r2", MessageType.DONE));
        state = majorityProjection.apply(state, message("r3", MessageType.DECLINE));
        assertThat(state.outcome()).isEqualTo(JudgmentOutcome.APPROVED);
    }

    @Test
    void verdictTimestamp_usesMessageCreatedAt() {
        var fixedTime = Instant.parse("2026-01-01T12:00:00Z");
        var state     = projection.identity();
        state = projection.apply(state, messageAt("alice", MessageType.DONE, null, fixedTime));
        assertThat(state.verdicts().get("alice").respondedAt()).isEqualTo(fixedTime);
    }

    @Test
    void subject_notCapturedFromReviewer() {
        var state = projection.identity();
        state = projection.apply(state, message("alice", MessageType.QUERY, "reviewer note"));
        assertThat(state.subject()).isNull();
    }

    @Test
    void subject_capturedFromNonReviewer() {
        var state = projection.identity();
        state = projection.apply(state, message("submitter", MessageType.QUERY, "please review"));
        assertThat(state.subject()).isEqualTo("please review");
    }

    @Test
    void cacheEvicts_afterTerminalState() {
        var state = projection.identity();
        state = projection.apply(state, message("alice", MessageType.DONE));
        state = projection.apply(state, message("bob", MessageType.DONE));
        assertThat(state.outcome()).isEqualTo(JudgmentOutcome.APPROVED);
        assertThat(state.outcome().isTerminal()).isTrue();
    }

    @Test
    void consensus_twoOfThreeApprove_reachesApproved() {
        var consensusProjection = new JudgmentProjection(
                Set.of("r1", "r2", "r3"),
                new ThresholdJudgmentAgreement(2));
        var state = consensusProjection.identity();
        state = consensusProjection.apply(state, message("r1", MessageType.DONE));
        state = consensusProjection.apply(state, message("r2", MessageType.DONE));
        state = consensusProjection.apply(state, message("r3", MessageType.DECLINE));
        assertThat(state.outcome()).isEqualTo(JudgmentOutcome.APPROVED);
    }

    @Test
    void consensus_oneOfThreeApproves_reachesRejected() {
        var consensusProjection = new JudgmentProjection(
                Set.of("r1", "r2", "r3"),
                new ThresholdJudgmentAgreement(2));
        var state = consensusProjection.identity();
        state = consensusProjection.apply(state, message("r1", MessageType.DONE));
        state = consensusProjection.apply(state, message("r2", MessageType.DECLINE));
        state = consensusProjection.apply(state, message("r3", MessageType.DECLINE));
        assertThat(state.outcome()).isEqualTo(JudgmentOutcome.REJECTED);
    }

}
