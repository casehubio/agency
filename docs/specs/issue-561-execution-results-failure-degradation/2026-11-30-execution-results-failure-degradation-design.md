# Execution Results, Failure Policy and Degradation Design

**Issue:** casehubio/agency#561
**Epic:** casehubio/agency#556 (repository audit)
**Date:** 2026-11-30
**Depends on:** #560 (driver state isolation — RunContext, stateless routing)

## Problem

The execution loop computes aggregation results and then discards them, `FailurePolicy` is mostly unread configuration, and the degradation path can replay a previous decision or race on its own state. Eleven confirmed findings.

## Findings and Fixes

### Group 1: Execution loop results & failure handling

#### A26 — Listener exceptions abort the run

**Root cause:** All `notify*()` methods in `AbstractExecutionDriver` iterate listeners in bare for-loops with no try/catch. Any listener exception aborts the execution and can mask the original error. `Escalated` results never call `transition()` to update state. `LedgerExecutionListener` and `MetricsListener` omit aggregation and judgment events despite `ExecutionEventListener` declaring those callbacks.

**Fix:**
1. Wrap every listener callback in `AbstractExecutionDriver.notify*()` methods with try/catch that logs and continues. Never let a listener exception abort the execution.
2. Add `transition()` calls for `Escalated` results — transition to a new `ExecutionState.Escalated` state (if one exists) or `Complete` before returning.
3. Add `onAggregation` and `onJudgment` overrides to `LedgerExecutionListener` and `MetricsListener`.

#### A5 — Aggregation result never reaches termination or the final result

**Root cause:** `TerminationContext` has no `aggregationResult` field. The driver computes `AggregationResult` via the aggregation strategy, stores it in `run.lastAggregationResult`, but the `TerminationContext` passed to `model.termination().evaluate()` only receives `(state, iterationCount, elapsed, results)`.

Voting returns the raw result list as `Complete(ctx.results())` — not the aggregation winner. Tie is `Completed` not `Deadlocked`.

**Fix (D1):**
1. Add `Optional<AggregationResult> aggregationResult` to `TerminationContext`. Existing callers pass `Optional.empty()`. The driver passes the actual result.
2. `VotingBuilder`'s termination uses `ctx.aggregationResult()` to extract the winner from `AggregationResult.Resolved` and return `Complete(winner)`. For `Deadlocked`, return `TerminationDecision.Failed` with the deadlock reason, routed through `FailurePolicy.onDeadlock`.
3. `SupervisorBuilder`'s termination extracts the real result from aggregation, not the literal "Max iterations reached" string.

#### A13 — Auction never progresses past round 1

**Root cause:** `AuctionAggregation` reads `state.currentRound()` and `state.currentHighBid()` from `AggregationContext.state()`. The driver stores `AggregationResult.Partial` in `run.lastAggregationResult` but never feeds its next-state back to the next iteration's `AggregationContext`.

**Fix:** When `AggregationResult` is `Partial`, the driver must carry the partial's state into the next iteration's `AggregationContext`. Add an `Optional<Object> previousState` field to `AggregationContext`. The driver populates it from `Partial.nextState()` stored in `run.lastAggregationResult`.

#### A4 — LLM supervisor "done" maps to Failed

**Root cause:** `LlmSelectedRouting` maps an LLM response of `{"agent":"done"}` to `RoutingDecision.Unresolvable("LLM indicated task is complete")`. In the driver, `Unresolvable` → `FailurePolicy.onRoutingFailure() == FAIL` → `ExecutionResult.Failed`.

**Fix:** Add a `RoutingDecision.Done(@Nullable Object result)` variant to the sealed hierarchy. `LlmSelectedRouting` returns `Done` when the LLM signals completion. The driver handles `Done` by returning `ExecutionResult.Completed(done.result())` with the aggregated results from the last iteration.

#### A14 — MajorityVote counts failures and is plurality

**Root cause:** `MajorityVote.aggregate()` groups by `r.output()` including failure agents whose output is an error message string. With 5 agents where 2 fail with the same error, the error message "wins" with 2 votes. Tie returns `Deadlocked` but nothing handles it.

**Fix:**
1. Filter out `AgentResult` entries with `status == FAILURE` before counting votes.
2. Require actual majority (>50% of non-failure results), not plurality. If no majority, return `Deadlocked`.
3. `Deadlocked` is handled by the driver via `FailurePolicy.onDeadlock` (see A6).

#### A6 — FailurePolicy retry, backoff, and exhaustion unread

**Root cause:** `FailurePolicy` has `AgentRetryPolicy(maxRetries, backoff, backoffStrategy, onExhausted)`, `RoutingFailureAction.RETRY_BROADER`, and `AggregationFailureAction.RETRY_DIFFERENT`. No code reads these fields. `RETRY_BROADER` re-runs the same routing (hot loop). Sequence continues past failed steps and returns the last error text as `Completed`.

**Fix (D2):**
1. **Agent retry in the driver loop:** When `AgentResult.status == FAILURE`, check `failurePolicy.agentRetry()`. If retries remain, apply backoff (sleep per `backoffStrategy` × attempt), re-invoke the agent. After exhaustion, apply `onExhausted` (FAIL, ESCALATE, or SKIP). Track retry counts per agent in `RunContext`.
2. **RETRY_BROADER:** On `Unresolvable`, if `onRoutingFailure == RETRY_BROADER`, expand candidates and re-route. Currently not implemented because candidate expansion requires a `candidateExpander` function that doesn't exist. For now: treat `RETRY_BROADER` same as `FAIL` with a log warning. Add a TODO for when candidate expansion is designed.
3. **Sequence failure handling:** `SequenceBuilder`'s loop must check each agent result for failure. If an agent fails (after retry exhaustion), apply `FailurePolicy` — don't silently continue to the next step.
4. **Aggregation deadlock handling:** When aggregation returns `Deadlocked`, check `failurePolicy.onDeadlock()`: FAIL → `ExecutionResult.Failed`, ESCALATE → `ExecutionResult.Escalated`, RETRY_DIFFERENT → re-run aggregation with different candidates (same approach as RETRY_BROADER — log warning and FAIL for now).

#### A17 — Debate rounds are single turns; judge exception kills the Uni; `or()` evaluates both

**Root cause:** Three sub-issues:
1. Judge runs every iteration (every single agent turn), not at round boundaries (after all debaters have spoken).
2. Judge exception propagates uncaught — kills the entire execution.
3. `TerminationCondition.or()` evaluates both conditions even when the first is terminal, causing unnecessary side effects.

**Fix:**
1. **Judge round gating:** `JudgeConvergence.evaluate()` should track the number of agent results per round and only invoke the judge after a full round. Add `agentCount` to the constructor and check `ctx.results().size() % agentCount == 0` before invoking.
2. **Judge exception safety:** Wrap the `invoker.invoke()` call in `JudgeConvergence` with try/catch. On exception, return `TerminationDecision.Continue()` and log the error — don't fail the execution because the judge failed.
3. **`or()` short-circuit:** Change `TerminationCondition.or()` to evaluate the second condition only if the first returns `Continue`. This prevents unnecessary side effects (e.g. judge invocations) from the second condition when the first already decided.

### Group 2: Degradation concurrency fixes

#### A11 — LatencyDegradationTrigger CAS/timestamp race

**Root cause:** Line 62-63: `localState.compareAndSet(CLOSED, OPEN)` succeeds, then `openedAt = Instant.now()` is a separate volatile write. A concurrent `checkRecoveryTimeout()` reads `localState == OPEN` but sees `openedAt` from a previous OPEN period (or null on first open), potentially transitioning OPEN→HALF_OPEN immediately.

**Fix:** Set `openedAt` **before** the CAS, not after. Since only the CAS winner proceeds, setting it first is safe — if the CAS fails, the stale `openedAt` value is harmless (it's only read when `localState == OPEN`, and that thread didn't set it to OPEN). Same pattern on line 72-73 (HALF_OPEN→OPEN re-entry).

#### A23 — Cascade degradation is an irreversible latch

**Root cause:** `cascadeTriggered` is an `AtomicBoolean` set to `true` and never reset. The `degradedLoops` set uses `event.capability()` as key — if different loops share the same capability string, they collide. Recovery path removes from `degradedLoops` but can't undo the cascade once triggered.

**Fix:**
1. After cascade triggers fire, check if the threshold is no longer breached (loops recovered). If so, reset `cascadeTriggered` to `false` and deactivate cascade triggers.
2. Add a `reset()` method to `CascadeDegradationTrigger` for deactivation.
3. Use a composite key (loopName, not capability) for `degradedLoops` to avoid collisions. The `DegradedEvent.capability()` field is the loop name — verify this is unique per instance, or add `loopName` as a separate field.

#### A24 — DegradationAwareSummariser flag before timestamp race

**Root cause:** Line 51-52: `previouslyDegraded.compareAndSet(false, true)` wins, then `degradedSinceMs = System.currentTimeMillis()` is a separate write. A concurrent call at line 56 reads `degradedSinceMs == 0` → `elapsed = currentTimeMs - 0` → enormous value → immediate collapse.

**Fix:** Set `degradedSinceMs` **before** the CAS, same pattern as A11. If the CAS fails, the stale `degradedSinceMs` is harmless (only read when `previouslyDegraded == true`).

### Group 3: Budget/degradation null safety

#### A2 — Budget-denied / NoOp-degraded NPE on first call, stale replay on later calls

**Root cause:** `BudgetAwareSummariser` returns `CompletableFuture.completedFuture(previous)` on `BudgetGrant.Denied`. When `previous` is null (first call), this flows through `ContentSummariser.asSummariser()` → `List.of(out)` → NPE (`List.of(null)` throws). On later calls, it republishes the stale `previous` result as new output.

Same pattern in `NoOpHeuristicSummariser`.

**Fix:**
1. `ContentSummariser.asSummariser()`: null-guard `out` — if null, return `SummariseResult(List.of(), null)` (empty output list, null state) instead of `List.of(null)`.
2. `BudgetAwareSummariser`: on `Denied`, return `CompletableFuture.completedFuture(null)` instead of `previous`. The null signals "no output this batch" and the runner's null-guard handles it. Same for `NoOpHeuristicSummariser`.

## Implementation Order

The findings have dependency constraints:

1. **A26 first** — listener safety is a prerequisite for everything else; without it, adding listener calls for aggregation/judgment in later fixes can abort the run.
2. **A5 + A13** — aggregation plumbing (TerminationContext field, AggregationContext state feed-back). This is the shared root cause for voting, auction, and supervisor.
3. **A4** — RoutingDecision.Done variant (depends on A5 for the result to carry through).
4. **A14** — MajorityVote fix (depends on A5 for deadlock handling through FailurePolicy).
5. **A6** — FailurePolicy retry/backoff/exhaustion (depends on A5 for aggregation deadlock path, depends on A26 for listener safety during retries).
6. **A17** — Judge/termination fixes (depends on A5 for aggregation in TerminationContext).
7. **A2, A11, A23, A24** — independent of Group 1; can be done in any order after A26.

## Testing Strategy

Each finding gets a regression test that fails before the fix:
- **A4:** Test that supervisor with LLM returning "done" produces `ExecutionResult.Completed`, not `Failed`
- **A5:** Test that voting returns the aggregation winner, not the raw result list
- **A6:** Test agent retry with backoff; test sequence stops on failure
- **A11:** Concurrent test: open circuit breaker, verify recovery timeout respects the actual open time
- **A13:** Test auction progresses past round 1 with correct bid state
- **A14:** Test MajorityVote excludes failures; test tie produces Deadlocked
- **A17:** Test `or()` short-circuits; test judge exception doesn't kill execution
- **A2:** Test budget-denied on first call (previous==null) doesn't NPE
- **A23:** Test cascade recovery resets the latch
- **A24:** Concurrent test: first degradation sets timestamp before flag
- **A26:** Test listener exception doesn't abort execution; test Escalated transitions state

All tests are plain JUnit 5 + Mockito (no Quarkus runtime). Tests for `agency-core` classes live in the `agency` module.

## References

- AbstractExecutionDriver.java — execution loop, listener notification, aggregation storage
- TerminationContext.java — record missing aggregationResult field
- RoutingDecision.java — sealed hierarchy missing Done variant
- LlmSelectedRouting.java:109 — "done" mapped to Unresolvable
- MajorityVote.java — failure counting, plurality logic
- FailurePolicy.java — unread retry/backoff fields
- BudgetAwareSummariser.java:50 — returns previous on denied
- ContentSummariser.java:17 — List.of(null) NPE
- LatencyDegradationTrigger.java:62-63 — CAS/timestamp race
- CascadeHandler.java:46 — irreversible latch
- DegradationAwareSummariser.java:51-52 — flag/timestamp race
- #560 spec — RunContext, per-run state isolation (prerequisite)
- #561 issue — full finding list and acceptance criteria
