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

**Choice:** `NegotiationProjection.handleDecline()` checks after each rejection whether acceptance has become impossible, and calls `NegotiationFold.deadlock()` when it has. `AcceptancePolicy` gains an `isImpossible(NegotiationState)` default method (returning `false`). Drop `@FunctionalInterface` from `AcceptancePolicy` — no lambdas create it in production.
**Alternatives:**
- Leave deadlock detection to external termination conditions only — DEADLOCKED is never reached from messages alone, violating the acceptance criterion.
- Make `isImpossible()` a static utility instead of an SPI method — avoids SPI change but loses polymorphism for custom policies.
**Rationale:** Mirrors the existing accept-side check (`acceptancePolicy.isAccepted()`). Gives consumers an immediate signal without requiring termination condition configuration. `@FunctionalInterface` removal is safe — no lambdas found creating `AcceptancePolicy` in production. Default `false` means custom impls silently skip deadlock detection, which is acceptable for a bug-fix issue.
**Trade-offs:** AcceptancePolicy SPI gains a new method and loses `@FunctionalInterface`; existing implementations need updating with real `isImpossible()` logic.
**Sources:** NegotiationProjection.java:78 (accept-side pattern), NegotiationFold.java:79 (unused deadlock method), AcceptancePolicy.java:3 (@FunctionalInterface), issue acceptance criteria
**Exploration:** quick
**Status:** revised (decision review: drop @FunctionalInterface)

## D3: Pass AgreementPolicy to JudgmentProjection

**Choice:** `JudgmentProjection` takes a `JudgmentAgreementPolicy` at construction — a new projection-level interface operating on `JudgmentState` (not `List<JudgmentResponse>`). After each `submitVerdict()`, evaluate: all reviewers submitted and agreement reached → `approve()`; all submitted and no agreement → `reject()`. ESCALATED is not a projection-level outcome — `JudgmentVerdict.Decision` has only APPROVE and REJECT. ESCALATED is driven by `JudgmentPolicy` (the orchestrator), which is architecturally correct.
**Alternatives:**
- Reuse existing `AgreementPolicy` interface — type mismatch: it takes `List<JudgmentResponse>` (orchestrator type with `Object decision`, `Evidence`, `CallerIdentity`), but projection works with `JudgmentVerdict` (reviewer, Decision enum, reason, Instant). Impedance mismatch.
- Have `JudgmentRules.evaluate()` transition state via a callback — breaks the clean separation between projection (pure fold) and rules (advisory emission).
**Rationale:** A projection-level `JudgmentAgreementPolicy` taking `JudgmentState` avoids the type mismatch and keeps the projection self-contained. The existing `AgreementPolicy`/`ConsensusAgreement` continue to serve the orchestrator layer. Two agreement interfaces at two layers is cleaner than bridging incompatible types.
**Trade-offs:** Two agreement interfaces exist (projection-level and orchestrator-level). `JudgmentRules` agreement check becomes a pre-terminal advisory.
**Sources:** JudgmentProjection.java (only calls submitVerdict), JudgmentVerdict.java (Decision: APPROVE/REJECT only), JudgmentResponse.java (Object decision — different type), AgreementPolicy.java (takes List<JudgmentResponse>)
**Exploration:** quick
**Status:** revised (decision review: type mismatch found, new projection-level interface)
**Depends on:** D7 (clarifies the two-layer split)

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
- **Fan-out:** make genuinely parallel using `CompletableFuture`, consistent with `ChannelExecutionStrategy.FanIn`/`Barrier` patterns in agency. Partial failure semantics: a timed-out caller is a missing vote, not a veto — agreement evaluates over the responses that arrived. `ConsensusAgreement` UNANIMOUS mode naturally disagrees (count != total), MAJORITY can still agree with partial results.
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

**Choice:** Two agreement interfaces at two layers, both following the same quorum pattern:
- **Projection layer:** new `JudgmentAgreementPolicy` taking `JudgmentState` — used by `JudgmentProjection` to drive terminal state. Implementations: unanimous (all approve), majority (>50% approve), threshold (N approvals required).
- **Orchestrator layer:** existing `AgreementPolicy` taking `List<JudgmentResponse>` — used by `JudgmentPolicy` fan-out. `ConsensusAgreement` stays here, with B15 fixes (deterministic ties, threshold(0) validation).
Fix `ConsensusAgreement` bugs in place. Keep `NegotiationCompositeTermination` as-is (distinct first-non-Continue-wins semantics).
**Alternatives:**
- Create a shared interface across negotiation and judgment — the response types differ (`Response`/`JudgmentVerdict`/`JudgmentResponse`), requiring a common abstraction. More refactoring surface than a bug-fix issue warrants.
- Single agreement interface at the orchestrator level, with type bridging in the projection — adds impedance mismatch complexity.
**Rationale:** Two layers, two interfaces, same shape. Each operates on the natural types for its layer. No bridging code needed. Consistent design without forced coupling.
**Trade-offs:** Three quorum evaluator shapes exist (AcceptancePolicy, JudgmentAgreementPolicy, AgreementPolicy/ConsensusAgreement). Unification can happen later if consumers need it.
**Sources:** AcceptancePolicy.java (negotiation), AgreementPolicy.java (orchestrator), JudgmentVerdict.java vs JudgmentResponse.java (type mismatch), ConsensusAgreement.java (B15 bugs)
**Exploration:** quick
**Status:** revised (decision review: clarified two-layer split)
