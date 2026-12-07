# Terminal State Machines Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Focal issue:** #569 — Make negotiation, judgment and intention state machines reach their terminal states
**Issue group:** #569

**Goal:** Fix 11 audit findings (B3, B4, B6, B7, B14, B15, B16, B18, B20, B21, B23) so that negotiation, judgment, and intention state machines reach their terminal states from production code paths, with correct caching, timing, and lifecycle semantics.

**Architecture:** Each finding gets a regression test first (TDD). The shared protocol caching base (`CachingChannelProjector`) is extracted first since B4 and B6 depend on it. Then negotiation fixes (B3, B7, B16), judgment fixes (B4, B15, B23, B14), intention (B20), normative (B21), and coalition (B18) are addressed in dependency order. All changes are in `agency-core` except `DeadlineTermination` constructor changes that ripple to `agentic-yaml`.

**Tech Stack:** Java 17, JUnit 5, Mockito, AssertJ

## Global Constraints

- All findings marked P must be reproduced by a test before any fix
- All findings marked C get a test that demonstrates the broken behaviour, then the fix
- `mvn --batch-mode install` must be green after each batch
- No `@FunctionalInterface` on `AcceptancePolicy` after D2
- `JudgmentVerdict.Decision` has only APPROVE and REJECT — ESCALATED is orchestrator-only
- `round()` semantics on `NegotiationState` unchanged (returns `proposals.size()`)

---

## Batch 1: Shared caching base + negotiation deadlock + correlationId fix

### Task 1: Extract CachingChannelProjector

**Files:**
- Create: `agency-core/src/main/java/io/casehub/agency/deliberation/protocol/CachingChannelProjector.java`
- Create: `agency-core/src/test/java/io/casehub/agency/deliberation/protocol/CachingChannelProjectorTest.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/protocol/NegotiationProjectionEvaluator.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/protocol/JudgmentProtocol.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/conversation/protocol/ConversationProtocol.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/judgment/protocol/JudgmentProtocolTest.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/conversation/protocol/ConversationProtocolTest.java`

**Interfaces:**
- Produces: `CachingChannelProjector<S>` with `S project(UUID channelId, ChannelProjection<S> projection, Predicate<Object> participantMatcher, Object participants)` and `void evict(UUID channelId)`
- Consumes: `ChannelProjector` from qhorus-api (two-overload: full scan and incremental with `ProjectionResult<S>`)

- [ ] **Step 1: Write tests for CachingChannelProjector**

```java
package io.casehub.agency.deliberation.protocol;

import io.casehub.qhorus.api.channel.ChannelProjector;
import io.casehub.qhorus.api.spi.ChannelProjection;
import io.casehub.qhorus.api.spi.ProjectionResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CachingChannelProjectorTest {

    @Mock ChannelProjector projector;
    @Mock ChannelProjection<String> projection;

    @Test
    void firstCall_fullScan() {
        var channelId = UUID.randomUUID();
        var result = mock(ProjectionResult.class);
        when(result.state()).thenReturn("state1");
        when(projector.project(eq(channelId), any(ChannelProjection.class))).thenReturn(result);

        var caching = new CachingChannelProjector<String>(projector);
        var participants = Set.of("a", "b");
        var state = caching.project(channelId, projection, participants::equals, participants);

        assertThat(state).isEqualTo("state1");
        verify(projector).project(eq(channelId), any(ChannelProjection.class));
    }

    @Test
    void secondCall_sameParticipants_incremental() {
        var channelId = UUID.randomUUID();
        var result1 = mock(ProjectionResult.class);
        var result2 = mock(ProjectionResult.class);
        when(result1.state()).thenReturn("state1");
        when(result2.state()).thenReturn("state2");
        when(projector.project(eq(channelId), any(ChannelProjection.class))).thenReturn(result1);
        when(projector.project(eq(channelId), any(ChannelProjection.class), eq(result1))).thenReturn(result2);

        var caching = new CachingChannelProjector<String>(projector);
        var participants = Set.of("a", "b");
        caching.project(channelId, projection, participants::equals, participants);
        var state = caching.project(channelId, projection, participants::equals, participants);

        assertThat(state).isEqualTo("state2");
        verify(projector).project(eq(channelId), any(ChannelProjection.class), eq(result1));
    }

    @Test
    void participantsChange_fullScan() {
        var channelId = UUID.randomUUID();
        var result1 = mock(ProjectionResult.class);
        var result2 = mock(ProjectionResult.class);
        when(result1.state()).thenReturn("state1");
        when(result2.state()).thenReturn("state2");
        when(projector.project(eq(channelId), any(ChannelProjection.class))).thenReturn(result1).thenReturn(result2);

        var caching = new CachingChannelProjector<String>(projector);
        caching.project(channelId, projection, Set.of("a", "b")::equals, Set.of("a", "b"));

        var newParticipants = Set.of("a", "b", "c");
        var state = caching.project(channelId, projection, newParticipants::equals, newParticipants);

        assertThat(state).isEqualTo("state2");
        verify(projector, times(2)).project(eq(channelId), any(ChannelProjection.class));
    }

    @Test
    void evict_nextCall_fullScan() {
        var channelId = UUID.randomUUID();
        var result1 = mock(ProjectionResult.class);
        var result2 = mock(ProjectionResult.class);
        when(result1.state()).thenReturn("state1");
        when(result2.state()).thenReturn("state2");
        when(projector.project(eq(channelId), any(ChannelProjection.class))).thenReturn(result1).thenReturn(result2);

        var caching = new CachingChannelProjector<String>(projector);
        var participants = Set.of("a", "b");
        caching.project(channelId, projection, participants::equals, participants);
        caching.evict(channelId);
        var state = caching.project(channelId, projection, participants::equals, participants);

        assertThat(state).isEqualTo("state2");
        verify(projector, times(2)).project(eq(channelId), any(ChannelProjection.class));
        verify(projector, never()).project(eq(channelId), any(ChannelProjection.class), any(ProjectionResult.class));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=CachingChannelProjectorTest`
Expected: FAIL — class does not exist

- [ ] **Step 3: Implement CachingChannelProjector**

```java
package io.casehub.agency.deliberation.protocol;

import io.casehub.qhorus.api.channel.ChannelProjector;
import io.casehub.qhorus.api.spi.ChannelProjection;
import io.casehub.qhorus.api.spi.ProjectionResult;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

public class CachingChannelProjector<S> {

    private final ChannelProjector projector;
    private final ConcurrentHashMap<UUID, CachedProjection<S>> cache = new ConcurrentHashMap<>();

    public CachingChannelProjector(ChannelProjector projector) {
        this.projector = Objects.requireNonNull(projector);
    }

    public S project(UUID channelId, ChannelProjection<S> projection,
                     Predicate<Object> participantMatcher, Object participants) {
        CachedProjection<S> cached = cache.get(channelId);
        ProjectionResult<S> result;

        if (cached != null && participantMatcher.test(cached.participants())) {
            result = projector.project(channelId, projection, cached.result());
        } else {
            result = projector.project(channelId, projection);
        }

        cache.put(channelId, new CachedProjection<>(result, participants));
        return result.state();
    }

    public void evict(UUID channelId) {
        cache.remove(channelId);
    }

    record CachedProjection<S>(ProjectionResult<S> result, Object participants) {}
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn --batch-mode test -pl agency-core -Dtest=CachingChannelProjectorTest`
Expected: PASS

- [ ] **Step 5: Migrate NegotiationProjectionEvaluator to use CachingChannelProjector**

Replace the inline `ConcurrentHashMap<UUID, CachedProjection>` and `CachedProjection` record in `NegotiationProjectionEvaluator` with a `CachingChannelProjector<NegotiationState>` field. The `projectState()` method becomes a one-line delegation. Keep the `evictCache()` call after terminal state detection.

- [ ] **Step 6: Migrate JudgmentProtocol to use CachingChannelProjector**

Same pattern: replace inline cache with `CachingChannelProjector<JudgmentState>`. Keep terminal eviction.

- [ ] **Step 7: Migrate ConversationProtocol to use CachingChannelProjector**

Same pattern: replace inline cache with `CachingChannelProjector<ConversationState>`. No eviction (conversations are open-ended).

- [ ] **Step 8: Run all protocol tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest="NegotiationProjectionEvaluatorTest,NegotiationProtocolTest,JudgmentProtocolTest,ConversationProtocolTest,CachingChannelProjectorTest"`
Expected: PASS

- [ ] **Step 9: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/deliberation/protocol/CachingChannelProjector.java agency-core/src/test/java/io/casehub/agency/deliberation/protocol/CachingChannelProjectorTest.java agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/protocol/NegotiationProjectionEvaluator.java agency-core/src/main/java/io/casehub/agency/deliberation/judgment/protocol/JudgmentProtocol.java agency-core/src/main/java/io/casehub/agency/deliberation/conversation/protocol/ConversationProtocol.java agency-core/src/test/java/io/casehub/agency/deliberation/judgment/protocol/JudgmentProtocolTest.java agency-core/src/test/java/io/casehub/agency/deliberation/conversation/protocol/ConversationProtocolTest.java
git commit -m "feat(#569): extract CachingChannelProjector — shared protocol caching base (B6)"
```

### Task 2: Negotiation deadlock detection (B3) + correlationId fix (B7)

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/AcceptancePolicy.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/UnanimousAcceptance.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/MajorityAcceptance.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/ThresholdAcceptance.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/NegotiationProjection.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/negotiation/NegotiationProjectionTest.java`

**Interfaces:**
- Modifies: `AcceptancePolicy` — adds `default boolean isImpossible(NegotiationState state) { return false; }`, removes `@FunctionalInterface`
- Consumes: `NegotiationFold.deadlock(state)`

- [ ] **Step 1: Write failing test — deadlock on unanimous rejection**

```java
@Test
void allPartiesReject_unanimousPolicy_reachesDeadlocked() {
    var policy = new UnanimousAcceptance();
    var projection = new NegotiationProjection(Set.of("alice", "bob", "carol"), policy);

    var state = projection.identity();
    state = projection.apply(state, propose("alice", "p1", "Let's do X"));
    state = projection.apply(state, decline("bob", "p1", "No"));

    // After one rejection, unanimous acceptance is impossible
    assertThat(state.outcome()).isEqualTo(NegotiationOutcome.DEADLOCKED);
}
```

The test helper methods `propose()` and `decline()` create `MessageView` stubs with appropriate `MessageType`, `sender()`, `correlationId()`, `content()`, and `createdAt()`. Use the existing test helper pattern from `NegotiationProjectionTest`.

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest="NegotiationProjectionTest#allPartiesReject_unanimousPolicy_reachesDeadlocked"`
Expected: FAIL — state stays PENDING

- [ ] **Step 3: Write failing test — proposer DECLINE with wrong correlationId (B7)**

```java
@Test
void proposerDecline_wrongCorrelationId_doesNotWithdraw() {
    var policy = new UnanimousAcceptance();
    var projection = new NegotiationProjection(Set.of("alice", "bob"), policy);

    var state = projection.identity();
    state = projection.apply(state, propose("alice", "p1", "Let's do X"));
    state = projection.apply(state, decline("alice", "wrong-id", "Changed mind"));

    // Should NOT withdraw — correlationId doesn't match active proposal
    assertThat(state.outcome()).isNotEqualTo(NegotiationOutcome.WITHDRAWN);
    assertThat(state.outcome()).isEqualTo(NegotiationOutcome.PENDING);
}
```

- [ ] **Step 4: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest="NegotiationProjectionTest#proposerDecline_wrongCorrelationId_doesNotWithdraw"`
Expected: FAIL — state becomes WITHDRAWN

- [ ] **Step 5: Implement fixes**

**AcceptancePolicy.java** — remove `@FunctionalInterface`, add default method:
```java
public interface AcceptancePolicy {
    boolean isAccepted(NegotiationState state);

    default boolean isImpossible(NegotiationState state) {
        return false;
    }
}
```

**UnanimousAcceptance.java** — add `isImpossible()`:
```java
@Override
public boolean isImpossible(NegotiationState state) {
    Proposal active = state.activeProposal();
    if (active == null) return false;
    return state.responses().values().stream()
            .anyMatch(r -> r.decision() == PartyDecision.REJECTED);
}
```

**MajorityAcceptance.java** — add `isImpossible()`:
```java
@Override
public boolean isImpossible(NegotiationState state) {
    Proposal active = state.activeProposal();
    if (active == null) return false;
    long nonProposerCount = state.parties().stream()
            .filter(p -> !p.equals(active.proposer())).count();
    if (nonProposerCount == 0) return false;
    long rejectedCount = state.responses().entrySet().stream()
            .filter(e -> !e.getKey().equals(active.proposer()))
            .filter(e -> e.getValue().decision() == PartyDecision.REJECTED).count();
    return rejectedCount > nonProposerCount / 2;
}
```

**ThresholdAcceptance.java** — add `isImpossible()`:
```java
@Override
public boolean isImpossible(NegotiationState state) {
    Proposal active = state.activeProposal();
    if (active == null) return false;
    long nonProposerCount = state.parties().stream()
            .filter(p -> !p.equals(active.proposer())).count();
    long acceptedCount = state.responses().entrySet().stream()
            .filter(e -> !e.getKey().equals(active.proposer()))
            .filter(e -> e.getValue().decision() == PartyDecision.ACCEPTED).count();
    long remaining = nonProposerCount - state.responses().entrySet().stream()
            .filter(e -> !e.getKey().equals(active.proposer())).count();
    // remaining = parties that haven't responded yet (excluding proposer)
    long respondedNonProposer = state.responses().entrySet().stream()
            .filter(e -> !e.getKey().equals(active.proposer())).count();
    long unresponded = nonProposerCount - respondedNonProposer;
    return acceptedCount + unresponded < minAcceptances;
}
```

**NegotiationProjection.java** — fix `handleDecline()`:
1. Add correlationId check to proposer withdraw path (B7)
2. After rejection, check `acceptancePolicy.isImpossible()` and call `NegotiationFold.deadlock()` (B3)

```java
private NegotiationState handleDecline(NegotiationState state, MessageView message) {
    Proposal active = state.activeProposal();
    if (active == null) return state;

    if (active.proposer().equals(message.sender())
            && active.proposalId().equals(message.correlationId())) {
        String reason = message.content() != null ? message.content() : "";
        return NegotiationFold.withdraw(state, message.sender(), reason,
                message.createdAt());
    }

    if (!active.proposalId().equals(message.correlationId())) return state;

    String reason = message.content() != null ? message.content() : "";
    NegotiationState updated = NegotiationFold.reject(state, message.sender(), reason,
            message.createdAt());

    if (acceptancePolicy.isImpossible(updated)) {
        return NegotiationFold.deadlock(updated);
    }
    return updated;
}
```

- [ ] **Step 6: Run tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest="NegotiationProjectionTest"`
Expected: PASS

- [ ] **Step 7: Write additional tests for majority and threshold deadlock**

Add tests for `MajorityAcceptance.isImpossible()` and `ThresholdAcceptance.isImpossible()`.

- [ ] **Step 8: Run full negotiation test suite**

Run: `mvn --batch-mode test -pl agency-core -Dtest="NegotiationProjectionTest,NegotiationFoldTest,NegotiationProtocolTest"`
Expected: PASS

- [ ] **Step 9: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/ agency-core/src/test/java/io/casehub/agency/deliberation/negotiation/
git commit -m "feat(#569): negotiation reaches DEADLOCKED + correlationId fix (B3, B7)"
```

### Task 3: DeadlineTermination + MaxRoundsTermination (B16)

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/DeadlineTermination.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/MaxRoundsTermination.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/negotiation/TerminationConditionTest.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/protocol/NegotiationRules.java`
- Modify: `agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/registry/TerminationConditionRegistry.java`

**Interfaces:**
- Modifies: `DeadlineTermination` constructor — adds `Clock` overload (original preserved for backward compat)
- Modifies: `MaxRoundsTermination.evaluate()` — fires after complete round, not before

- [ ] **Step 1: Write failing test — stalled negotiation times out**

```java
@Test
void stalledNegotiation_clockPastDeadline_completes() {
    var fixedClock = Clock.fixed(Instant.parse("2026-07-01T12:00:00Z"), ZoneOffset.UTC);
    var tc = new DeadlineTermination(Instant.parse("2026-07-01T11:00:00Z"), fixedClock);
    var state = new NegotiationState(
            List.of(new Proposal("p1", "alice", "content", 1,
                    Instant.parse("2026-07-01T10:00:00Z"), ProposalStatus.ACTIVE)),
            Set.of("alice", "bob"), Map.of(), NegotiationOutcome.PENDING);
    var ctx = new TerminationContext<>(state, 1, null);
    assertThat(tc.evaluate(ctx)).isInstanceOf(TerminationDecision.Complete.class);
}
```

- [ ] **Step 2: Run test to verify it fails**

Expected: FAIL — current implementation compares proposal time, not clock time

- [ ] **Step 3: Write failing test — MaxRounds waits for responses**

```java
@Test
void maxRounds_proposalSubmitted_waitForResponses() {
    var tc = new MaxRoundsTermination(1);
    var state = new NegotiationState(
            List.of(new Proposal("p1", "alice", "content", 1,
                    Instant.now(), ProposalStatus.ACTIVE)),
            Set.of("alice", "bob"), Map.of(), NegotiationOutcome.PENDING);
    var ctx = new TerminationContext<>(state, 1, null);
    // Round 1 proposal submitted but bob hasn't responded — should NOT fire
    assertThat(tc.evaluate(ctx)).isEqualTo(TerminationDecision.Continue.INSTANCE);
}
```

- [ ] **Step 4: Run test to verify it fails**

Expected: FAIL — current fires immediately when `round() >= maxRounds`

- [ ] **Step 5: Implement fixes**

**DeadlineTermination.java:**
```java
public record DeadlineTermination(Instant deadline, Clock clock)
        implements TerminationCondition<NegotiationState> {

    public DeadlineTermination(Instant deadline) {
        this(deadline, Clock.systemUTC());
    }

    public DeadlineTermination {
        Objects.requireNonNull(deadline);
        Objects.requireNonNull(clock);
    }

    @Override
    public TerminationDecision evaluate(TerminationContext<NegotiationState> context) {
        if (clock.instant().isAfter(deadline)) {
            return new TerminationDecision.Complete("Deadline exceeded");
        }
        return TerminationDecision.Continue.INSTANCE;
    }
}
```

**MaxRoundsTermination.java:**
```java
@Override
public TerminationDecision evaluate(TerminationContext<NegotiationState> context) {
    NegotiationState state = context.state();
    if (state.round() > maxRounds) {
        return new TerminationDecision.Complete("Max rounds reached (" + maxRounds + ")");
    }
    if (state.round() == maxRounds) {
        Proposal active = state.activeProposal();
        if (active != null) {
            long nonProposerCount = state.parties().stream()
                    .filter(p -> !p.equals(active.proposer())).count();
            if (state.responses().size() >= nonProposerCount) {
                return new TerminationDecision.Complete("Max rounds reached (" + maxRounds + ")");
            }
        }
    }
    return TerminationDecision.Continue.INSTANCE;
}
```

**TerminationConditionRegistry.java** — pass `Clock.systemUTC()` explicitly (the new two-arg constructor):
```java
case TerminationSpec.Deadline dl ->
        (TerminationCondition<T>) new DeadlineTermination(
                java.time.Instant.now().plus(dl.timeout()), Clock.systemUTC());
```

- [ ] **Step 6: Run tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest="TerminationConditionTest" && mvn --batch-mode test -pl agentic-yaml -Dtest="TerminationConditionRegistryTest"`
Expected: PASS

- [ ] **Step 7: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/DeadlineTermination.java agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/MaxRoundsTermination.java agency-core/src/test/java/io/casehub/agency/deliberation/negotiation/TerminationConditionTest.java agency-core/src/main/java/io/casehub/agency/deliberation/negotiation/protocol/NegotiationRules.java agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/registry/TerminationConditionRegistry.java
git commit -m "feat(#569): clock-based DeadlineTermination + complete-round MaxRounds (B16)"
```

- [ ] **Step 8: Run full build**

Run: `mvn --batch-mode install`
Expected: BUILD SUCCESS

## Batch 2: Judgment terminal state + ConsensusAgreement + JointIntention

### Task 4: JudgmentAgreementPolicy + JudgmentProjection terminal state (B4, B23)

**Files:**
- Create: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/protocol/JudgmentAgreementPolicy.java`
- Create: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/protocol/UnanimousJudgmentAgreement.java`
- Create: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/protocol/MajorityJudgmentAgreement.java`
- Create: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/protocol/ThresholdJudgmentAgreement.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/protocol/JudgmentProjection.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/protocol/JudgmentProtocol.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/judgment/protocol/JudgmentProjectionTest.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/judgment/protocol/JudgmentProtocolTest.java`

**Interfaces:**
- Produces: `JudgmentAgreementPolicy` with `boolean isAgreed(JudgmentState state)` — projection-level interface
- Modifies: `JudgmentProjection` constructor — takes `(Set<String> reviewers, JudgmentAgreementPolicy agreementPolicy)`
- Modifies: `JudgmentProjection.apply()` — uses `message.createdAt()` instead of `Instant.now()` (B23), evaluates agreement after each verdict

- [ ] **Step 1: Write failing test — judgment reaches APPROVED after all approve**

```java
@Test
void allReviewersApprove_unanimous_reachesApproved() {
    var policy = new UnanimousJudgmentAgreement();
    var projection = new JudgmentProjection(Set.of("r1", "r2"), policy);

    var state = projection.identity();
    state = projection.apply(state, doneMessage("r1"));
    assertThat(state.outcome()).isEqualTo(JudgmentOutcome.PENDING);

    state = projection.apply(state, doneMessage("r2"));
    assertThat(state.outcome()).isEqualTo(JudgmentOutcome.APPROVED);
}
```

- [ ] **Step 2: Run test to verify it fails**

Expected: FAIL — outcome stays PENDING

- [ ] **Step 3: Write failing test — verdict uses message timestamp (B23)**

```java
@Test
void verdictTimestamp_usesMessageCreatedAt_notNow() {
    var policy = new UnanimousJudgmentAgreement();
    var projection = new JudgmentProjection(Set.of("r1"), policy);

    var fixedTime = Instant.parse("2026-01-01T12:00:00Z");
    var state = projection.identity();
    state = projection.apply(state, doneMessageAt("r1", fixedTime));

    assertThat(state.verdicts().get("r1").respondedAt()).isEqualTo(fixedTime);
}
```

- [ ] **Step 4: Run test to verify it fails**

Expected: FAIL — timestamp is `Instant.now()`, not `fixedTime`

- [ ] **Step 5: Write failing test — subject captured from non-reviewer only (B23)**

```java
@Test
void subject_capturedFromNonReviewerOnly() {
    var policy = new UnanimousJudgmentAgreement();
    var projection = new JudgmentProjection(Set.of("r1", "r2"), policy);

    var state = projection.identity();
    // A reviewer's verdict content is not the subject
    state = projection.apply(state, doneMessageWithContent("r1", "Looks good"));
    assertThat(state.subject()).isNull();

    // A non-reviewer's message is the subject
    state = projection.apply(state, messageFrom("submitter", "Please review this PR"));
    assertThat(state.subject()).isEqualTo("Please review this PR");
}
```

- [ ] **Step 6: Implement JudgmentAgreementPolicy and implementations**

```java
// JudgmentAgreementPolicy.java
package io.casehub.agency.deliberation.judgment.protocol;

@FunctionalInterface
public interface JudgmentAgreementPolicy {
    boolean isAgreed(JudgmentState state);
}

// UnanimousJudgmentAgreement.java
public record UnanimousJudgmentAgreement() implements JudgmentAgreementPolicy {
    @Override
    public boolean isAgreed(JudgmentState state) {
        if (!state.hasAllReviewed()) return false;
        return state.approvalCount() == state.reviewers().size();
    }
}

// MajorityJudgmentAgreement.java
public record MajorityJudgmentAgreement() implements JudgmentAgreementPolicy {
    @Override
    public boolean isAgreed(JudgmentState state) {
        if (!state.hasAllReviewed()) return false;
        return state.approvalCount() > state.reviewers().size() / 2;
    }
}

// ThresholdJudgmentAgreement.java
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
```

- [ ] **Step 7: Implement JudgmentProjection changes**

Update constructor to accept `JudgmentAgreementPolicy`. In `apply()`:
- Use `message.createdAt()` instead of `Instant.now()` (B23)
- After `submitVerdict()`, check `hasAllReviewed()` → if agreed `approve()`, else `reject()`
- Subject captured only from non-reviewer messages (B23)

- [ ] **Step 8: Update JudgmentProtocol to pass agreement policy**

`JudgmentProtocol` resolves `JudgmentAgreementPolicy` from `JudgmentRules` (default: unanimous). Pass it to `JudgmentProjection` constructor.

- [ ] **Step 9: Run tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest="JudgmentProjectionTest,JudgmentProtocolTest"`
Expected: PASS

- [ ] **Step 10: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/deliberation/judgment/protocol/ agency-core/src/test/java/io/casehub/agency/deliberation/judgment/protocol/
git commit -m "feat(#569): judgment reaches terminal state via JudgmentAgreementPolicy (B4, B23)"
```

### Task 5: ConsensusAgreement determinism + validation (B15)

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/ConsensusAgreement.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/judgment/ConsensusAgreementTest.java`

**Interfaces:**
- Modifies: `ConsensusAgreement.threshold(int)` — validates `required >= 1`
- Modifies: `ConsensusAgreement.evaluate()` — deterministic tie-breaking

- [ ] **Step 1: Write failing test — deterministic ties**

```java
@Test
void tiedDecisions_deterministicResult() {
    var agreement = ConsensusAgreement.majority();
    var r1 = new JudgmentResponse("APPROVE", List.of(), CallerIdentity.of("a", "agent"));
    var r2 = new JudgmentResponse("REJECT", List.of(), CallerIdentity.of("b", "agent"));

    var result1 = agreement.evaluate(List.of(r1, r2));
    var result2 = agreement.evaluate(List.of(r1, r2));

    // Both calls must produce the same result — deterministic
    assertThat(result1.getClass()).isEqualTo(result2.getClass());
    if (result1 instanceof AgreementResult.Agreed a1 && result2 instanceof AgreementResult.Agreed a2) {
        assertThat(a1.selectedResponse().decision()).isEqualTo(a2.selectedResponse().decision());
    }
}
```

- [ ] **Step 2: Write failing test — threshold(0) rejected**

```java
@Test
void threshold_zero_throwsException() {
    assertThatThrownBy(() -> ConsensusAgreement.threshold(0))
            .isInstanceOf(IllegalArgumentException.class);
}
```

- [ ] **Step 3: Implement fixes**

Replace `HashMap` grouping with `TreeMap` for deterministic ordering. Add validation `required >= 1` in `threshold()`.

- [ ] **Step 4: Run tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest="ConsensusAgreementTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/deliberation/judgment/ConsensusAgreement.java agency-core/src/test/java/io/casehub/agency/deliberation/judgment/ConsensusAgreementTest.java
git commit -m "feat(#569): deterministic ConsensusAgreement + threshold(0) guard (B15)"
```

### Task 6: JointIntention lifecycle guards (B20)

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/intention/JointIntention.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/intention/JointIntentionTest.java`

**Interfaces:**
- Modifies: `JointIntention.activate()`, `reconsider()`, `drop()`, `fulfill()`, `withPartyDropped()` — throw `IllegalStateException` on invalid transitions

- [ ] **Step 1: Write failing tests for each invalid transition**

```java
@Test
void droppedIntention_cannotActivate() {
    var intention = JointIntention.form("i1", "plan", Set.of("a", "b"), Instant.now())
            .activate().drop("cancelled");
    assertThatThrownBy(intention::activate)
            .isInstanceOf(IllegalStateException.class);
}

@Test
void fulfilledIntention_cannotDrop() {
    var intention = JointIntention.form("i1", "plan", Set.of("a", "b"), Instant.now())
            .activate().fulfill();
    assertThatThrownBy(() -> intention.drop("reason"))
            .isInstanceOf(IllegalStateException.class);
}

@Test
void formedIntention_cannotFulfill() {
    var intention = JointIntention.form("i1", "plan", Set.of("a", "b"), Instant.now());
    assertThatThrownBy(intention::fulfill)
            .isInstanceOf(IllegalStateException.class);
}

@Test
void formedIntention_cannotReconsider() {
    var intention = JointIntention.form("i1", "plan", Set.of("a", "b"), Instant.now());
    assertThatThrownBy(intention::reconsider)
            .isInstanceOf(IllegalStateException.class);
}
```

- [ ] **Step 2: Run tests to verify they fail**

Expected: FAIL — no guards, all transitions succeed

- [ ] **Step 3: Implement lifecycle guards**

Add guard checks to each method in `JointIntention`:

```java
public JointIntention activate() {
    if (status != IntentionStatus.FORMED && status != IntentionStatus.RECONSIDERING) {
        throw new IllegalStateException("Cannot activate from " + status);
    }
    return new JointIntention(intentionId, planDescription, committedParties,
            IntentionStatus.ACTIVE, formedAt, null);
}

public JointIntention reconsider() {
    if (status != IntentionStatus.ACTIVE) {
        throw new IllegalStateException("Cannot reconsider from " + status);
    }
    return new JointIntention(intentionId, planDescription, committedParties,
            IntentionStatus.RECONSIDERING, formedAt, null);
}

public JointIntention drop(String reason) {
    if (status.isTerminal()) {
        throw new IllegalStateException("Cannot drop from " + status);
    }
    return new JointIntention(intentionId, planDescription, committedParties,
            IntentionStatus.DROPPED, formedAt, reason);
}

public JointIntention fulfill() {
    if (status != IntentionStatus.ACTIVE) {
        throw new IllegalStateException("Cannot fulfill from " + status);
    }
    return new JointIntention(intentionId, planDescription, committedParties,
            IntentionStatus.FULFILLED, formedAt, null);
}

public JointIntention withPartyDropped(String party) {
    if (status.isTerminal()) {
        throw new IllegalStateException("Cannot drop party from " + status);
    }
    var remaining = new java.util.LinkedHashSet<>(committedParties);
    remaining.remove(party);
    return new JointIntention(intentionId, planDescription, remaining,
            remaining.isEmpty() ? IntentionStatus.DROPPED : status, formedAt,
            remaining.isEmpty() ? "All parties dropped" : dropReason);
}
```

- [ ] **Step 4: Run tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest="JointIntentionTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/deliberation/intention/JointIntention.java agency-core/src/test/java/io/casehub/agency/deliberation/intention/JointIntentionTest.java
git commit -m "feat(#569): JointIntention lifecycle guards (B20)"
```

- [ ] **Step 6: Run full build**

Run: `mvn --batch-mode install`
Expected: BUILD SUCCESS

## Batch 3: JudgmentPolicy + EscalationResolution + BottomUpFormation + docs

### Task 7: JudgmentPolicy ESCALATE + parallel fan-out + timeout (B14)

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/JudgmentPolicy.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/JudgmentDispatcher.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/judgment/DirectJudgmentDispatcher.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/judgment/JudgmentPolicyTest.java`

**Interfaces:**
- Modifies: `JudgmentDispatcher.dispatch()` — unchanged signature but `DirectJudgmentDispatcher` accepts `Duration` timeout
- Modifies: `JudgmentPolicy.evaluateFanOut()` — parallel dispatch via `CompletableFuture`
- Modifies: `JudgmentPolicy.dispatchAndVerify()` — ESCALATE returns `Escalated` immediately

- [ ] **Step 1: Write failing test — ESCALATE is first-class**

```java
@Test
void verifierEscalate_returnsEscalated_notRejected() {
    // Set up a verifier that returns TrustTooLow (an escalation signal)
    // Verify the result is JudgmentDecision.Escalated, not Rejected
}
```

- [ ] **Step 2: Write failing test — fan-out timeout**

```java
@Test
void directDispatcher_timeout_doesNotBlockIndefinitely() {
    // Set up a dispatcher with 100ms timeout
    // Mock agent that takes 10 seconds
    // Verify TimeoutException or failure response within reasonable time
}
```

- [ ] **Step 3: Implement fixes**

**DirectJudgmentDispatcher.java** — add `Duration` constructor parameter, change `.await().indefinitely()` to `.await().atMost(timeout)`.

**JudgmentPolicy.dispatchAndVerify()** — handle ESCALATE verifier result as first-class: when `VerifierFailurePolicy.ESCALATE`, return `JudgmentDecision.Escalated` immediately instead of breaking to `applyExhaustion()`.

**JudgmentPolicy.evaluateFanOut()** — dispatch callers via `CompletableFuture.supplyAsync()`, collect with `allOf()`, evaluate agreement over collected responses. Timed-out callers produce no response (missing vote).

- [ ] **Step 4: Run tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest="JudgmentPolicyTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/deliberation/judgment/ agency-core/src/test/java/io/casehub/agency/deliberation/judgment/
git commit -m "feat(#569): JudgmentPolicy ESCALATE + parallel fan-out + timeout (B14)"
```

### Task 8: EscalationResolution guard (B21)

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/normative/EscalationResolution.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/normative/ConflictResolutionTest.java`

**Interfaces:**
- Modifies: `EscalationResolution.resolve()` — guards against < 2 decisions

- [ ] **Step 1: Write failing test — single decision**

```java
@Test
void singleDecision_returnsItAsWinner_noEscalation() {
    var resolution = new EscalationResolution<>("escalate");
    var single = new NormDecision<>("source", "decision", 1,
            NormSpecificity.UNIVERSAL, Instant.now());
    var result = resolution.resolve(List.of(single));
    assertThat(result.winner().decision()).isEqualTo("decision");
    assertThat(result.method()).isNotEqualTo(ResolutionMethod.ESCALATION);
}

@Test
void emptyInput_throwsException() {
    var resolution = new EscalationResolution<>("escalate");
    assertThatThrownBy(() -> resolution.resolve(List.of()))
            .isInstanceOf(IllegalArgumentException.class);
}
```

- [ ] **Step 2: Implement fix**

```java
@Override
public NormResolution<T> resolve(List<NormDecision<T>> conflicting) {
    if (conflicting.isEmpty()) {
        throw new IllegalArgumentException("Cannot resolve empty decision list");
    }
    if (conflicting.size() == 1) {
        return new NormResolution<>(conflicting.get(0), List.of(),
                "Single decision — no conflict", ResolutionMethod.PRIORITY);
    }
    var escalation = new NormDecision<>("escalation", escalationDecision, 0,
            NormSpecificity.UNIVERSAL, java.time.Instant.now());
    return new NormResolution<>(escalation, List.copyOf(conflicting),
            "Conflict detected — escalating (" + conflicting.size() + " conflicting norms)",
            ResolutionMethod.ESCALATION);
}
```

- [ ] **Step 3: Run tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest="ConflictResolutionTest"`
Expected: PASS

- [ ] **Step 4: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/deliberation/normative/EscalationResolution.java agency-core/src/test/java/io/casehub/agency/deliberation/normative/ConflictResolutionTest.java
git commit -m "feat(#569): EscalationResolution guard for < 2 decisions (B21)"
```

### Task 9: BottomUpFormationOrchestrator fixes (B18)

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/deliberation/coalition/formation/BottomUpFormationOrchestrator.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/deliberation/coalition/formation/BottomUpFormationOrchestratorTest.java`

**Interfaces:**
- Modifies: `BottomUpFormationOrchestrator.propose()` — subscribe before dispatch, rollback on partial join, unique channel names

- [ ] **Step 1: Write failing test — race condition (P — reproduce first)**

Test that the observer subscription is wired before the PROPOSE message is sent. Use a mock `MessageDispatcher` that fires the observer callback synchronously during dispatch.

- [ ] **Step 2: Write failing test — partial join rollback**

Test that when `joinGroup()` fails for one member, previously joined members are rolled back via `leaveGroup()`.

- [ ] **Step 3: Implement fixes**

1. Move `messageDispatcher.dispatch()` inside the emitter block, after subscription
2. Wrap `joinGroup()` in try-catch with rollback
3. Append UUID suffix to channel name

- [ ] **Step 4: Run tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest="BottomUpFormationOrchestratorTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/deliberation/coalition/formation/BottomUpFormationOrchestrator.java agency-core/src/test/java/io/casehub/agency/deliberation/coalition/formation/
git commit -m "feat(#569): formation orchestrator race + rollback + channel reuse (B18)"
```

### Task 10: Documentation + final verification

**Files:**
- Modify: `docs/guides/consumer-guide.md`
- Modify: `docs/guides/contributor-guide.md`
- Modify: `CLAUDE.md`

**Interfaces:**
- None — documentation only

- [ ] **Step 1: Update consumer-guide.md**

Update negotiation section: document `AcceptancePolicy.isImpossible()`, deadlock detection behaviour, `DeadlineTermination` Clock parameter.
Update judgment section: document `JudgmentAgreementPolicy`, projection-level agreement, ESCALATED is orchestrator-only.
Update intention section: document lifecycle guards and valid transitions.

- [ ] **Step 2: Update CLAUDE.md**

Update relevant key directories entries for new types (`CachingChannelProjector`, `JudgmentAgreementPolicy`).

- [ ] **Step 3: Run full build**

Run: `mvn --batch-mode install`
Expected: BUILD SUCCESS

- [ ] **Step 4: Commit**

```bash
git add docs/ CLAUDE.md
git commit -m "docs(#569): update guides for terminal state machine fixes"
```

## References

- [2026-12-07-terminal-state-machines-design.md] — design spec this plan implements
- `AcceptancePolicy.java:3` — `@FunctionalInterface` to drop
- `NegotiationProjection.java:88` — proposer DECLINE check without correlationId
- `JudgmentProjection.java:33-40` — `Instant.now()` in verdict timestamps
- `JudgmentState.java:26-28` — `hasAllReviewed()`, `approvalCount()`, `rejectionCount()` methods
- `ConsensusAgreement.java:37-41` — HashMap nondeterminism + threshold(0)
- `DeadlineTermination.java:19` — proposal-time comparison
- `MaxRoundsTermination.java:14` — fires before round completion
- `JointIntention.java:29-55` — no lifecycle guards
- `EscalationResolution.java:12` — no size guard
- `BottomUpFormationOrchestrator.java:118-131` — dispatch before subscribe
- `TerminationConditionRegistry.java:74` — DeadlineTermination construction
- `ChannelProjector` (qhorus-api) — two-overload projection API
- casehubio/agency#569, casehubio/agency#556, casehubio/agency#574
