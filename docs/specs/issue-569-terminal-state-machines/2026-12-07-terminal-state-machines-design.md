# Design: Make negotiation, judgment and intention state machines reach terminal states

**Issue:** casehubio/agency#569
**Epic:** casehubio/agency#556 (repository audit)
**Date:** 2026-12-07

## Problem

Negotiation can never reach DEADLOCKED and judgment never becomes terminal, because the fold methods that set those states are called only from tests. Protocol caches leak or thrash, and deadline/round limits misfire. `JointIntention` has no lifecycle guards — terminal states can be reversed. These are 11 findings from the audit (B3, B4, B6, B7, B14, B15, B16, B18, B20, B21, B23).

## Scope

Three deliberation state machines (negotiation, judgment, intention), their protocol/channel wiring, the coalition formation orchestrator that depends on negotiation, and the normative conflict resolution edge case. All changes are in `agency-core`.

Out of scope: conversation protocol caching (addressed in #568), swarm coordination (#571), engine-adapter judgment (#565).

## Design

### 1. Shared protocol caching base (B4, B6)

The three `ChannelProtocol` implementations (Conversation, Negotiation, Judgment) copy the same caching scaffold with three different eviction behaviours. Extract a generic `CachingChannelProjector<S>` that all three protocol evaluators delegate to.

**Shape:**

```java
public class CachingChannelProjector<S> {
    private final ChannelProjector projector;
    private final ConcurrentHashMap<UUID, CachedProjection<S>> cache;

    public S project(UUID channelId, ChannelProjection<S> projection,
                     Predicate<Object> participantMatcher, Object participants) {
        // incremental projection with cache hit/miss logic
    }

    public void evict(UUID channelId) { cache.remove(channelId); }
}
```

Each protocol evaluator constructs a `CachingChannelProjector<S>` and delegates projection to it. Eviction is called explicitly when the projected state is terminal. Conversation (no terminal state) never evicts — this is correct for conversations, which are open-ended.

The `participantMatcher` parameter replaces the per-protocol `matches()` check — negotiation matches on parties, judgment on reviewers, conversation on participants. The cache key is `channelId`; the participant set is part of the cache-hit check.

### 2. Negotiation reaches DEADLOCKED (B3)

Add `isImpossible(NegotiationState)` as a default method (returning `false`) to `AcceptancePolicy`. Drop `@FunctionalInterface` from `AcceptancePolicy` — no lambdas create it in production. After each rejection in `NegotiationProjection.handleDecline()`, check whether the remaining unresponded parties can still reach the acceptance threshold. If not, call `NegotiationFold.deadlock()`.

**Implementation per policy:**
- `UnanimousAcceptance.isImpossible()`: any rejection makes it impossible
- `MajorityAcceptance.isImpossible()`: rejections exceed half of non-proposer parties
- `ThresholdAcceptance.isImpossible()`: remaining unresponded + accepted < threshold

Custom `AcceptancePolicy` implementations that don't override `isImpossible()` will silently skip deadlock detection (default `false`). This is acceptable — no custom implementations exist outside agency, and the default is safe (never falsely deadlocks).

### 3. Judgment reaches terminal state (B4)

`JudgmentProjection` takes a new `JudgmentAgreementPolicy` at construction — a projection-level interface operating on `JudgmentState`. After each `submitVerdict()`, evaluate:
- All reviewers have submitted and agreement is reached → `JudgmentFold.approve()`
- All reviewers have submitted and no agreement → `JudgmentFold.reject()`

**Two agreement layers exist by design:**
- **Projection layer:** `JudgmentAgreementPolicy` takes `JudgmentState` (which holds `Map<String, JudgmentVerdict>` with `Decision.APPROVE`/`REJECT`). Implementations: unanimous, majority, threshold — same quorum pattern as negotiation's `AcceptancePolicy`.
- **Orchestrator layer:** existing `AgreementPolicy` takes `List<JudgmentResponse>` (which holds `Object decision`, `Evidence`, `CallerIdentity`). `ConsensusAgreement` stays here, with B15 fixes.

These are different types at different layers — no bridging needed. ESCALATED is not a projection-level outcome (`JudgmentVerdict.Decision` has only APPROVE and REJECT). ESCALATED is driven by `JudgmentPolicy` (the orchestrator), which is architecturally correct.

The `JudgmentRules` agreement advisory becomes a pre-terminal warning (emitted when quorum is approaching but not yet reached) rather than the driver of terminal state.

### 4. Proposer DECLINE correlationId check (B7)

In `NegotiationProjection.handleDecline()`, add a correlationId check before the proposer-withdraw path. A proposer DECLINE only triggers withdrawal when the correlationId matches the active proposal. DECLINEs with non-matching correlationIds from the proposer fall through to the standard rejection path (or are ignored if correlationId doesn't match at all).

### 5. ConsensusAgreement determinism and validation (B15)

- **Nondeterministic ties:** replace `HashMap` iteration with deterministic tie-breaking. When multiple decisions have the same count, use a stable ordering (e.g., `TreeMap` or sort by decision string). This makes the result predictable in tests and production.
- **`threshold(0)` always agrees:** validate that `required >= 1` in the `threshold()` factory method. Zero threshold is meaningless — there's no quorum if zero responses suffice.

### 6. DeadlineTermination and MaxRoundsTermination (B16)

**DeadlineTermination:**
- Compare `clock.instant()` against the configured deadline (not proposal time)
- Constructor takes `Instant deadline` and `Clock clock` (default `Clock.systemUTC()` for backward compatibility)
- A stalled negotiation with no new proposals now correctly times out

**MaxRoundsTermination:**
- A "round" is a complete proposal-response cycle
- Fire when `round() > maxRounds` (past the limit entirely), or when `round() == maxRounds` and all non-proposer parties have responded to the current proposal
- `round()` semantics are unchanged — it still returns proposal count. The termination condition uses `state.responses().size()` vs `state.parties().size() - 1` (minus proposer) to determine round completeness

**NegotiationRules deadline:**
- Already uses `Instant.now()` — correct semantics, but should use injected `Clock` for consistency and testability

### 7. JointIntention lifecycle guards (B20)

Enforce a strict state machine with `IllegalStateException` on invalid transitions:

| Method | Allowed from | Rejects from |
|--------|-------------|--------------|
| `activate()` | FORMED, RECONSIDERING | ACTIVE, DROPPED, FULFILLED |
| `reconsider()` | ACTIVE | FORMED, RECONSIDERING, DROPPED, FULFILLED |
| `drop(reason)` | FORMED, ACTIVE, RECONSIDERING | DROPPED, FULFILLED |
| `fulfill()` | ACTIVE | FORMED, RECONSIDERING, DROPPED, FULFILLED |
| `withPartyDropped()` | FORMED, ACTIVE, RECONSIDERING | DROPPED, FULFILLED |

### 8. JudgmentPolicy fixes (B14)

**ESCALATE handling:** In `dispatchAndVerify()`, when verifier returns `VerificationResult.TrustTooLow` or any escalation signal, return `JudgmentDecision.Escalated` immediately instead of falling through to `applyExhaustion()`. For `EscalationChain`, a verifier ESCALATE on one caller means "skip to next caller in the chain" — only escalate the entire judgment when the chain is exhausted.

**Parallel fan-out:** `evaluateFanOut()` dispatches all callers in parallel using `CompletableFuture.supplyAsync()`, collects all responses, then evaluates agreement. This is consistent with `ChannelExecutionStrategy.FanIn`/`Barrier` patterns. **Partial failure semantics:** a timed-out caller is a missing vote, not a veto — agreement evaluates over the responses that arrived. `ConsensusAgreement` UNANIMOUS mode naturally disagrees (count != total), MAJORITY can still agree with partial results.

**Timeout:** `DirectJudgmentDispatcher` accepts a `Duration` timeout parameter. Change `.await().indefinitely()` to `.await().atMost(timeout)`. Timeout produces a failure response (not an exception) so agreement evaluation can proceed with partial results if the failure policy permits.

### 9. BottomUpFormationOrchestrator fixes (B18)

**Race condition:** Subscribe to the observer *before* sending the PROPOSE message. Move the `messageDispatcher.dispatch()` call inside the `Uni.createFrom().emitter()` block, after the subscription is wired.

**Partial rollback:** Wrap `joinGroup()` calls in a try-catch. On failure, call `groupLifecycle.leaveGroup()` for already-joined members, then return `FormationResult.negotiationFailed("partial join failure")`.

**Channel reuse:** Append a unique suffix (e.g., round number or UUID) to the channel name to prevent reuse of paused channels from prior formation attempts.

### 10. EscalationResolution guard (B21)

Add a size guard: if the input list has fewer than 2 decisions, there is no conflict to escalate. Return the single decision as the winner (consistent with the four sibling strategies), or for empty input, throw `IllegalArgumentException`.

### 11. JudgmentProjection timestamp and subject (B23)

- Use `message.createdAt()` instead of `Instant.now()` for verdict timestamps — makes replay produce identical state to incremental processing
- Subject should only be captured from the first message sent by a non-reviewer (the submitter), not from any message with non-null content. A reviewer's verdict content is a verdict, not the subject under review

## Testing strategy

Each finding gets a regression test that fails before the fix:
- Findings marked **P** (B6, B18) are reproduced by a test before any fix is written
- Findings marked **C** get a test that demonstrates the broken behaviour, then the fix

Key test scenarios:
- Negotiation where all non-proposers reject → reaches DEADLOCKED
- Judgment where all reviewers submit verdicts → reaches APPROVED/REJECTED
- Stalled negotiation with clock past deadline → times out
- JointIntention: DROPPED.activate() → IllegalStateException
- JudgmentPolicy fan-out with slow caller → timeout, not indefinite block
- ConsensusAgreement with tied decisions → deterministic result

## Impact on public API

| Change | Breaking? | Migration |
|--------|-----------|-----------|
| `AcceptancePolicy.isImpossible()` added, `@FunctionalInterface` dropped | Yes (SPI) | Implement in existing impls; default method returning `false` for backward compat. No lambdas create `AcceptancePolicy` in production |
| `JudgmentProjection` constructor takes `JudgmentAgreementPolicy` | Yes | Callers must supply policy (JudgmentProtocol passes it through). New interface, not a change to existing `AgreementPolicy` |
| `DeadlineTermination` constructor takes `Clock` | No | Overloaded constructor; original preserved |
| `JointIntention` lifecycle guards | Potentially | Any caller relying on permissive transitions needs updating |
| `DirectJudgmentDispatcher` takes `Duration` | Yes | Constructor parameter added |
| `ConsensusAgreement.threshold(0)` rejected | Yes | Was always a bug — no valid use case |
| `EscalationResolution` rejects < 2 decisions | Yes | Was always a bug — single-decision escalation is nonsensical |

## References

- casehubio/agency#569 — issue with all findings
- casehubio/agency#556 — parent epic (repository audit)
- casehubio/agency#574 — route issue (ordering context)
- casehubio/agency#568 — sibling: conversation protocol fixes (shares caching pattern)
- `NegotiationProjection.java` — negotiation fold dispatch
- `JudgmentProjection.java` — judgment fold dispatch
- `JointIntention.java` — intention lifecycle
- `JudgmentPolicy.java` — judgment dispatch/verify pipeline
- `ConsensusAgreement.java` — agreement evaluation
- `DeadlineTermination.java`, `MaxRoundsTermination.java` — termination conditions
- `BottomUpFormationOrchestrator.java` — coalition formation
- `EscalationResolution.java` — normative conflict resolution
- `ConversationProtocol.java` — reference caching pattern from #568
