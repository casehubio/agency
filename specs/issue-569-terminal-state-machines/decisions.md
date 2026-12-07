## D1: Extract shared caching base for protocol evaluators

**Choice:** Extract a shared `CachingProtocolEvaluator` base that all three protocol implementations (Conversation, Negotiation, Judgment) use
**Alternatives:**
- Keep independent inline caching — fix eviction bugs separately in each. Duplication remains and will drift again.
**Rationale:** The three implementations copy the same caching scaffold with three different eviction behaviours. A shared base eliminates the duplication that caused these bugs and makes future eviction policy changes one-site.
**Trade-offs:** Slightly more indirection; each protocol loses the ability to silently diverge (which is a feature, not a cost).
**Sources:** Issue #569 notes ("one bounded caching base fixes B4 and B6"), ConversationProtocol.java, NegotiationProjectionEvaluator.java, JudgmentProtocol.java
**Exploration:** quick
**Status:** captured

## D2: Detect negotiation deadlock in the projection

**Choice:** `NegotiationProjection.handleDecline()` checks after each rejection whether acceptance has become impossible, and calls `NegotiationFold.deadlock()` when it has. `AcceptancePolicy` gains an `isImpossible(NegotiationState)` method.
**Alternatives:**
- Leave deadlock detection to external termination conditions only — DEADLOCKED is never reached from messages alone, violating the acceptance criterion.
**Rationale:** Mirrors the existing accept-side check (`acceptancePolicy.isAccepted()`). Gives consumers an immediate signal without requiring termination condition configuration.
**Trade-offs:** AcceptancePolicy SPI gains a new method; existing implementations need updating.
**Sources:** NegotiationProjection.java:78 (accept-side pattern), NegotiationFold.java:79 (unused deadlock method), issue acceptance criteria
**Exploration:** quick
**Status:** captured

## D3: Pass AgreementPolicy to JudgmentProjection

**Choice:** `JudgmentProjection` takes an `AgreementPolicy` at construction and evaluates agreement after each `submitVerdict()`. When all reviewers have submitted and agreement is reached → `approve()`. When all have submitted and no agreement → `reject()`.
**Alternatives:**
- Have `JudgmentRules.evaluate()` transition state via a callback — breaks the clean separation between projection (pure fold) and rules (advisory emission).
**Rationale:** Mirrors `NegotiationProjection(parties, acceptancePolicy)` exactly. Keeps the projection self-contained. Protocol cache evicts correctly since state becomes terminal.
**Trade-offs:** `JudgmentRules` agreement check becomes redundant advisory (can warn before terminal, or be simplified).
**Sources:** JudgmentProjection.java (only calls submitVerdict), JudgmentFold.java (unused approve/reject/escalate), NegotiationProjection.java (pattern to follow)
**Exploration:** quick
**Status:** captured
**Depends on:** D7 (agreement policy shape)

## D4: DeadlineTermination uses clock time; MaxRounds fires after complete round

**Choice:**
- `DeadlineTermination`: compare `Instant.now()` (via injected `Clock`) against the configured deadline. Accept a `Clock` parameter for testability.
- `MaxRoundsTermination`: fire when `round() == maxRounds` and all parties have responded, or when `round() > maxRounds`. Prevents cutting off a proposal before anyone can answer.
- `NegotiationRules`: align its deadline check with the same clock-based semantics. Keep both relative Duration (rules) and absolute Instant (termination condition) as valid use cases.
**Alternatives:**
- Keep proposal-time-based deadline — stalled negotiations never time out.
- Keep MaxRounds firing before responses — the Nth proposal is submitted but can never be answered.
**Rationale:** A deadline means "this negotiation must conclude by time X" — the clock is what matters. A round means a complete proposal-response cycle, not just a proposal being submitted.
**Trade-offs:** `DeadlineTermination` constructor changes (adds `Clock`); `MaxRoundsTermination` needs access to party count or response state to know when a round is complete.
**Sources:** DeadlineTermination.java:19, MaxRoundsTermination.java:14, NegotiationRules.java:126 (three inconsistent definitions)
**Exploration:** quick
**Status:** captured

## D5: JointIntention enforces lifecycle transition guards

**Choice:** Enforce a strict state machine. Allowed transitions:
- `activate()`: from FORMED or RECONSIDERING only
- `reconsider()`: from ACTIVE only
- `drop(reason)`: from FORMED, ACTIVE, or RECONSIDERING
- `fulfill()`: from ACTIVE only
- `withPartyDropped()`: from any non-terminal state
Terminal states (DROPPED, FULFILLED) reject all transitions with `IllegalStateException`.
**Alternatives:**
- Keep permissive transitions — any method from any state. Violates state machine semantics and makes lifecycle reasoning impossible.
**Rationale:** A state machine without guards is just a status field. DROPPED should not re-activate; FULFILLED should not be dropped. Reconsidering requires re-commitment before fulfilment.
**Trade-offs:** Existing callers that relied on permissive transitions will need updating (none found in production code).
**Sources:** JointIntention.java:29 (no guards), IntentionStatus.java (isTerminal exists but unused)
**Exploration:** quick
**Status:** captured

## D6: JudgmentPolicy — ESCALATE is first-class, fan-out is parallel, timeout is wired

**Choice:**
- **ESCALATE:** treat as first-class outcome in `dispatchAndVerify()` — return `JudgmentDecision.Escalated` immediately. For EscalationChain, ESCALATE from one caller means "skip to next caller in chain."
- **Fan-out:** make genuinely parallel using `CompletableFuture`, consistent with `ChannelExecutionStrategy.FanIn`/`Barrier` patterns in agency.
- **Timeout:** wire `dispatchTimeout` through to `DirectJudgmentDispatcher` — change `.await().indefinitely()` to `.await().atMost(duration)`. Accept Duration on the dispatcher.
**Alternatives:**
- Keep sequential fan-out — contradicts the name and is slower.
- Keep infinite await — a single unresponsive caller blocks the entire judgment forever.
**Rationale:** These are "make the code do what its API promises" fixes. The timeout field exists, the fan-out name implies parallelism, the ESCALATE verdict should escalate.
**Trade-offs:** Parallel dispatch changes error semantics (partial failures possible); timeout introduces a new failure mode (timeout as rejection vs escalation — use rejection with reason).
**Sources:** JudgmentPolicy.java:53-130, DirectJudgmentDispatcher.java:24, ChannelExecutionStrategy (parallel pattern)
**Exploration:** quick
**Status:** captured

## D7: Unify judgment agreement onto negotiation's AcceptancePolicy pattern

**Choice:** Judgment's new `AgreementPolicy` for D3 follows the same shape as negotiation's `AcceptancePolicy` — both evaluate "has a quorum of responses met a threshold." Fix `ConsensusAgreement` bugs (B15: nondeterministic ties, threshold(0)) in place. Keep `NegotiationCompositeTermination` as-is since it has distinct first-non-Continue-wins semantics vs `TerminationCondition.or()`.
**Alternatives:**
- Create a shared interface across negotiation and judgment — the response types differ (`Response` vs `JudgmentVerdict`), requiring a common abstraction. More refactoring surface than a bug-fix issue warrants.
**Rationale:** Same shape without shared types keeps scope manageable. The AcceptancePolicy pattern is proven; judgment follows it without coupling.
**Trade-offs:** Two parallel quorum evaluator shapes exist (not unified by a common interface), but they're consistent in design. Unification can happen later if consumers need it.
**Sources:** AcceptancePolicy (3 impls), ConsensusAgreement (3 modes in one class), issue notes ("three separate definitions")
**Exploration:** quick
**Status:** captured
