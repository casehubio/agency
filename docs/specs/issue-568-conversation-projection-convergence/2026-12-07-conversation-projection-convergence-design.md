# Correct Conversation Projection, Turn-Taking and Convergence

**Issue:** casehubio/agency#568
**Epic:** casehubio/agency#556 (repository audit)
**Date:** 2026-12-07

## Overview

Nine bugs from the 2026-11-29 audit across conversation protocol, orchestrator, convergence detection, common ground analysis, channel execution strategies, and dispatch utilities. The conversation subsystem's core threading, turn-taking, and convergence detection are broken end-to-end.

## B5: DefaultConversationProjection point routing

### Problem

`isPointInitiator()` returns `true` for every non-infrastructure message. This means replies (DONE, DECLINE, RESPONSE) create new points instead of being appended to existing threads via `respondToPoint()`. Combined with `ConversationFold.createPoint()` doing `points.put()` (overwrite), threads are always length 1 and a DECLINE erases the claim it disputes.

### Fix

Change `isPointInitiator()` to return `true` only for initiating message types. The parent `ConversationProjection.apply()` uses this to decide create-vs-respond routing. Non-initiating messages should be routed to `respondToPoint()` using `correlationId` as the pointId to find the parent thread.

The exact set of initiating types depends on the conversation protocol. For `DefaultConversationProjection`, initiating types are those with no `correlationId` or with types like PROPOSE, CLAIM, QUESTION. Everything else (RESPONSE, DONE, DECLINE) is a response.

### API impact

Behavioral change only — `DefaultConversationProjection` is a concrete class, not an SPI. Consumers get correct threading where they previously got single-entry threads.

## B9: ConversationChannelAdapter metadata pass-through

### Problem

Three sub-issues:
1. Response dispatcher builds `MessageDispatch` without `correlationId`, `topic`, or `targetId`
2. Sentinel mismatch: adapter uses `@@conv:` while `ChannelMessageMeta` uses `CH:`
3. Built-in renderer always returns `""`

### Fix

1. Pass `correlationId`, `topic`, and `targetId` from the agent response through to `MessageDispatch`
2. Use `@@conv:` consistently as the conversation sentinel
3. Wire a real renderer — either `ConversationRenderer` or a configurable `Function<ConversationState, String>`

### API impact

Internal fix. The adapter's constructor may gain a renderer parameter.

## B10: extractContext passes null target

### Problem

`extractContext()` hardcodes `targetId` as `null` and `entryType` as `""`. `AddressedTurnPolicy.nextResponders()` checks `targetId` to select the addressed agent — it always returns empty because targetId is always null. An existing test asserts the empty result as expected behavior, enshrining the bug.

### Fix

Extract `targetId` and `entryType` from the message. The message metadata (via sentinel-prefixed headers) or message fields carry this information. Update the existing test to assert correct selection — the test currently validates the broken behavior.

### API impact

None — `extractContext` is a private method. `TurnContext` record is unchanged.

## B11: External terminate() handling

### Problem

Three sub-issues:
1. `terminated = false` at start of `converse()` discards pre-subscription termination
2. Loop exit always reports `Complete("Queue drained")` regardless of whether `terminated` caused the exit
3. No timeout on agent invocations — `.await().indefinitely()` blocks forever if an agent hangs; no way to cancel in-flight work

### Fix

1. Remove the `terminated = false` reset at start of `converse()`. If `terminate()` was called before `converse()`, the method should return immediately with `Cancelled`.
2. After the loop, check `terminated` and return `Cancelled("External termination requested")` instead of `Complete("Queue drained")`.
3. Replace `.await().indefinitely()` with `.await().atMost(timeout)` using a configurable timeout (default 60 seconds). Check `terminated` between iterations.

### API impact

`ConversationOutcome.terminationDecision` can now be `Cancelled` — consumers should handle this. `ConversationOrchestrator` may gain a timeout configuration parameter.

## B12: Convergence ordering, Jaccard, divide-by-zero

### Problem

Four sub-bugs in `ConvergencePolicies.structural()` and `ConversationRules`:
1. Empty-body messages have Jaccard similarity 1.0 (empty set vs empty set) → false DEADLOCK
2. `staleRounds = 0` causes divide-by-zero in the confidence formula
3. DEADLOCK and DIMINISHING_RETURNS are checked before CONSENSUS — a conversation with all points established but high similarity reports DEADLOCK, not CONSENSUS
4. `ConversationRules.evaluateConvergence()` announces "convergence detected" for any high-confidence signal, including DEADLOCK

### Fix

1. Guard Jaccard: when both sets are empty, return 0.0 (no similarity signal, not perfect similarity)
2. Guard `staleRounds = 0`: return PROGRESSING with confidence 0.0
3. Reorder checks: CONSENSUS first (all established → consensus regardless of similarity), then DEADLOCK, then DIMINISHING_RETURNS
4. `ConversationRules`: check `signal.state()` — only announce convergence for CONSENSUS or CONVERGING states, not for DEADLOCK or DIMINISHING_RETURNS

### API impact

Behavioral — convergence signals now report correct states. No signature changes.

## B13: Self-acknowledgment and sticky disputes

### Problem

In `CommonGroundAnalyser.buildContext()`:
1. `acknowledgedBy` includes the point's author when they send DONE on their own point — a point's author should not count toward acknowledgment quorum
2. `disputedBy` is never cleared — if agent X sends DECLINE then later DONE, X remains in `disputedBy` permanently. The point appears both acknowledged and disputed.

### Fix

1. When building `acknowledgedBy`, skip entries where the sender is the point's author
2. When building `acknowledgedBy` with DONE/RESPONSE, also remove the sender from `disputedBy` — the later action supersedes the earlier dispute

### API impact

Behavioral only. `ParticipantContext` and `CommonGroundState` are unchanged structurally.

## B19: FanIn and Barrier parallelism

### Problem

`FanIn` and `Barrier` in `ChannelExecutionStrategy` are line-for-line identical sequential loops. Neither dispatches agent invocations in parallel. The consumer guide documents FanIn as "gather results from multiple agents" and Barrier as "wait for all agents before proceeding" — in practice they're indistinguishable.

### Fix

Both should dispatch agent invocations in parallel using virtual threads or `CompletableFuture`:
- **FanIn:** Submit all invocations concurrently. As each completes, dispatch its result immediately via the message sink.
- **Barrier:** Submit all invocations concurrently. Collect all results. After the last completes, dispatch all results together.

### API impact

Behavioral. Message sinks must be thread-safe for FanIn (concurrent dispatch). For Barrier, dispatch is still sequential (after collection), so no concurrency requirement on the sink.

## B22: ChannelMessageMeta.encode escaping

### Problem

`encode()` writes keys and values directly without escaping. Values containing `|` create spurious field splits, `=` shifts key/value boundaries, and `\n\n` masquerades as the header/body separator. The existing round-trip test only uses clean values.

### Fix

Reject values containing `|`, `=`, or `\n\n` with `IllegalArgumentException` in `encode()`. Metadata headers should be short identifiers and numbers — rich content belongs in the body, not metadata. Add round-trip tests with special characters to verify rejection.

### API impact

`encode()` now throws `IllegalArgumentException` for invalid values. Callers passing `|` or `=` in values were already silently corrupting data — the exception surfaces the problem.

## B24: ChannelAgentDispatcher error classification

### Problem

Two sub-issues:
1. If `messageSink.accept()` throws, the outer catch labels it "Sub-agent analysis failed" — the agent succeeded, the sink failed
2. If `onError` throws in the inner catch (for `AgentResultParseException`), the outer catch fires `onError` again — double invocation

### Fix

1. Wrap `messageSink.accept()` in its own try-catch with a distinct error message ("Message dispatch failed for channel {channelId}")
2. Use a boolean `errorReported` flag to prevent double `onError` invocation

### API impact

None — `onError` is a protected method. Error messages change but these are logged strings, not API.

## Sub-claims closed as not-a-bug

None — all findings confirmed.

## Testing Strategy

Each finding gets a failing test first (TDD):

| Finding | Test class | Test name pattern |
|---------|-----------|-------------------|
| B5 | `DefaultConversationProjectionTest` | `reply_appendedToExistingThread` |
| B9 | `ConversationChannelAdapterTest` | `dispatch_passesCorrelationIdAndTarget` |
| B10 | `ConversationOrchestratorTest` | `addressedTurnPolicy_selectsTargetedParticipant` |
| B11 | `ConversationOrchestratorTest` | `terminate_yieldsCancelledOutcome`, `preSubscriptionTerminate_immediatelyCancels` |
| B12 | `ConvergencePoliciesTest` | `structural_consensusNotShadowedByDeadlock`, `structural_emptyBodiesNotDeadlock`, `structural_staleRoundsZeroNoException` |
| B13 | `CommonGroundAnalyserTest` | `authorNotInAcknowledgedBy`, `disputeWithdrawnOnDone` |
| B19 | `ChannelExecutionStrategyTest` | `fanIn_dispatchesInParallel`, `barrier_collectsThenDispatches` |
| B22 | `ChannelMessageMetaTest` | `encode_rejectsPipeInValue`, `encode_rejectsEqualsInValue` |
| B24 | `ChannelAgentDispatcherTest` | `sinkFailure_labeledAsDispatchError`, `onError_notFiredTwice` |

## Implementation Order

Grouped by dependency and package proximity:

1. **B22** (ChannelMessageMeta) — independent utility, no dependencies
2. **B24** (ChannelAgentDispatcher) — independent utility
3. **B5** (DefaultConversationProjection) — foundational: B9 and B10 depend on correct projection
4. **B9** (ConversationChannelAdapter) — depends on B5 for correct sentinel/routing
5. **B13** (CommonGroundAnalyser) — independent of orchestrator fixes
6. **B12** (ConvergencePolicies) — depends on B13 for correct common ground state
7. **B10** (ConversationOrchestrator extractContext) — depends on B5 for correct message metadata
8. **B11** (ConversationOrchestrator terminate) — same class as B10, done after
9. **B19** (FanIn/Barrier) — independent, done last as it's the most structural change

## References

- `agency-core/.../deliberation/conversation/protocol/DefaultConversationProjection.java:24` — B5
- `agency-core/.../deliberation/conversation/ConversationFold.java:34` — B5
- `agency-core/.../communication/channel/ConversationChannelAdapter.java:52,107` — B9
- `agency-core/.../deliberation/conversation/orchestration/ConversationOrchestrator.java:182,85,168` — B10, B11
- `agency-core/.../deliberation/conversation/ConvergencePolicies.java:24-50` — B12
- `agency-core/.../deliberation/conversation/protocol/ConversationRules.java:152` — B12
- `agency-core/.../deliberation/conversation/CommonGroundAnalyser.java:54-77` — B13
- `agency-core/.../communication/channel/ChannelExecutionStrategy.java:42-134` — B19
- `agency-core/.../communication/dispatch/ChannelMessageMeta.java:49` — B22
- `agency-core/.../communication/dispatch/ChannelAgentDispatcher.java:66` — B24
- casehubio/agency#568 — focal issue
- casehubio/agency#556 — parent audit epic
