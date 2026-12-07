# Make swarm, topology and multi-swarm coordination correct per case

**Issue:** casehubio/agency#571
**Date:** 2026-12-07
**Branch:** issue-571-swarm-multi-swarm-correct

## Problem

Topologies and swarm coordination hold per-case state in shared instances,
builders can't route, and multi-swarm coordination has concurrency and logic
bugs. 15 findings from the 2026-11-29 audit, decomposed into 9 child issues
(#581–#589).

Three findings are already fixed in the codebase (C5, C10, C15) and need
regression tests only. The remaining 12 findings require code changes.

## Approach

#589 (per-case state extraction) first — it is the structural foundation.
All subsequent fixes build on clean per-case isolation. All work lands in
one branch with clear commit boundaries per child issue.

## Phase 0: Verify already-fixed findings

Write regression tests for three findings confirmed fixed by code reading:

- **C5** (completion semantics): `MultiSwarmTopology.handleSwarmEvent()`
  correctly checks `completedMembers.containsAll(descriptor.agentIds())`
  before publishing Completion. Test: one member finishing does NOT trigger
  Completion; all members finishing does.
- **C10** (listener bridge per-case): `SwarmCoordinationListenerBridge` now
  uses `ConcurrentHashMap<UUID, SwarmEventSource>` keyed by caseId. Test:
  two cases bind independently, events route to correct case.
- **C15** (notification drain): `drainNotifications()` uses `poll()` loop.
  Test: concurrent add during drain does not lose the added notification.

Update child issues #582 and #586 to reflect reduced scope.

## Phase 1: Per-case state extraction (#589)

`CoordinationTopology.configure(TopologyContext)` already returns
`TopologyRuntime`. The contract is correct. The problem is that some
topologies store per-case state in topology instance fields rather than
in the returned runtime.

### MultiSwarmTopology (severe)

Move all per-case maps from topology fields into `MultiSwarmRuntime`:
`latestProgress`, `resourceClaims`, `completedDomains`, `completedMembers`,
`pendingNotifications`, `pendingConflicts`, `beliefSet`, `relevanceScorers`,
`escalationGates`.

Move all per-case methods (`processSignal()`, `processL1Finding()`,
`processL1Progress()`, `processL2Finding()`, `processResourceClaim()`,
`handleSwarmEvent()`) into `MultiSwarmRuntime`.

The topology becomes a stateless factory holding only builder-configured
strategies and factories (conflict mediator, consistency checker, etc.).

### GraduatedTopology (broken convenience constructor)

Remove the two-arg constructor `(Map<String, String> agentRoles,
GraduationState graduationState)` that wraps a fixed instance as
`() -> graduationState`. This shares one `GraduationState` across all
cases. The factory constructor is correct — it creates fresh state per
`configure()`.

### CentralisedTopology (shared coordinationContext risk)

The generic `C` coordinationContext is captured by reference in
`RoutingReasoner`. If `C` is mutable, two cases share its state via
their reasoners. Fix: document the immutability requirement on the type
parameter via `@Immutable` annotation or Javadoc. The coordination
context is configuration, not per-case state — callers should not mutate
it after construction. Add a defensive test that verifies two runtimes
from the same topology share context identity but do not cross-contaminate.

### HiveTopology (shared patternAdapter)

`patternAdapter` is shared across all runtimes. Currently safe because
`onFeedback()` is empty, but Phase 7 adds feedback routing. Fix: make
`patternAdapter` per-runtime (created by the topology factory per
`configure()` call), or ensure the adapter is stateless and delegates
all state to the runtime.

### HierarchicalTopology, HybridTopology (low risk)

Both already use immutable defensive copies of `agentRoles`. Verify
with tests that two concurrent `configure()` calls produce independent
runtimes with no shared mutable state.

## Phase 2: SwarmContext concurrency + builder wiring (#581)

### C25: Volatile compound updates

Add `synchronized` blocks around compound writes in `SwarmContext`:
- `onRoleChanged()`: writes `detectedRoles` then `swarmProgress`
- `onTeamFormed()`: writes `detectedTeams` then `swarmProgress`

Remove `volatile` from fields that are now under synchronized protection.
Keep `CopyOnWriteArrayList` for `completedMembers` (already correct).

### C3: Builder candidate wiring

Change `SwarmCoordinatorBuilder.buildTopology()` to require a non-null
`candidateSupplier`. Throw `IllegalStateException` at build time if not
set, rather than silently defaulting to `List::of` which produces a
topology that can never route.

## Phase 3: ProvisioningReasoner empty context (#583)

Populate `ProvisioningContext` from the `ObservationEvent` items in
`ProvisioningReasoner.summarise()`:
- Extract `requestedCapabilities` from observation content
- Pass `currentPolicy` from swarm state (available via the reasoner's
  context)

Fix `SwarmProvisioningAdvisorImpl.heuristicAdvice()` to handle null
signal fields gracefully (guard against null `activeSignals()`).

## Phase 4: CoordinationBus subscription handles + lifecycle (#587)

Replace lambda-identity unsubscribe with subscription handles:

```java
public Subscription subscribe(Predicate<MultiSwarmSignal> filter,
                               Consumer<MultiSwarmSignal> callback)
```

Returns `Subscription` with `cancel()`. Internally use
`ConcurrentHashMap<UUID, SubscriptionEntry>` keyed by subscription ID.

Add lifecycle guards:
- `subscribe()` after `close()` throws `IllegalStateException`
- `publish()` after `close()` is a no-op (log warning), not an exception

Subscriber exceptions are already caught and logged — keep this behavior.

## Phase 5: Listener bridge cleanup (#582)

The per-case routing via `ConcurrentHashMap<UUID, SwarmEventSource>` is
already implemented. Remaining work:

- Remove the deprecated `bind(SwarmEventSource)` method (or keep with
  `@Deprecated(forRemoval = true)` if consumers exist)
- Add `unbind(UUID caseId)` for case lifecycle cleanup
- Test concurrent case binding and event routing

## Phase 6: GraduationState full fix (#584)

### C12a: Floor/ceiling inversion

`upgrade()` checks `upgraded.ordinal() > floor.ordinal()` and clamps to
floor. This makes the floor act as a ceiling. Fix: the floor should
prevent *downgrade* below it. Move the floor check to `downgrade()`:
`if (downgraded.ordinal() < floor.ordinal()) return floor`.

### C12b: Unbounded CopyOnWriteArrayList churn

Replace `CopyOnWriteArrayList<AutonomySignal>` with `ArrayList` under
a lock. `CopyOnWriteArrayList.remove(0)` is O(n) with a full array copy.
Since `adjustScope()` already mutates the list, there's no concurrent
read benefit. Trim on add (maintain window invariant eagerly).

### C12c: Repeated downgrade

A single SCOPE_VIOLATION triggers downgrade + history wipe, so the agent
must re-earn all successes. Add a downgrade cooldown: after a downgrade,
skip subsequent SCOPE_VIOLATION downgrades for `cooldownWindow` signals.

### C12d: Global scope floor

`forceScope()` sets floors per agent (via `scopeFloors` map). Verify
this is per-agent, not global. If the floor is correctly per-agent,
this finding is a documentation issue.

## Phase 7: HivePatternAdapter structured feedback + sync (#585)

### C18: Feedback derived from result kind only

Add `FeedbackSignal` enum to the HivePatternAdapter:
```java
enum FeedbackSignal { APPROVE, REJECT, PARTIAL }
```

`mapToFeedback()` extracts `FeedbackSignal` from agent results via a
structured field, with text-parsing as fallback for backward compatibility.

Implement `onFeedback()` to route signals to `HiveRuntime`:
- APPROVE: reinforce current pattern type
- REJECT: trigger pattern type rotation
- PARTIAL: accumulate for threshold-based decision

### C19: BridgedRoleState reads outside synchronized blocks

`HiveRuntime.applyBridging()` is synchronized, but `describeTopology()`
reads `bridgedStates` without synchronization. Fix: either synchronize
reads on the same lock, or use `ConcurrentHashMap.forEach()` which is
weakly consistent (acceptable for description/diagnostics).

## Phase 8: MultiSwarmTopology remaining fixes (#586)

After Phase 1, all per-case state is in `MultiSwarmRuntime`. The C5 and
C15 regression tests from Phase 0 must pass in the new structure.

Additional work if needed after Phase 1 restructuring: verify the runtime
correctly initializes all maps per case and that `close()` cleans up
per-case state.

## Phase 9: Mediator and escalation fixes (#588)

### C16: Heuristic mediator awards latest claimer

`HeuristicConflictMediator` iterates claims and the last one wins.
Fix: sort claims by timestamp ascending, award to earliest claimer
(first-come-first-served semantics).

### C17: LLM mediator confidence not validated

`LlmConflictMediator` does not validate that the LLM-returned confidence
is in [0.0, 1.0]. Fix: clamp to [0.0, 1.0] with a warning log if out
of range.

`BudgetGatedConflictMediator` catches delegate exceptions and returns a
default result silently. Fix: log the exception at WARNING level and
propagate `MediationException` for non-budget errors. Only swallow
budget-exhaustion errors with a fallback.

### C6: Escalation gate uses global pending count

`processL1Progress()` computes `conflictLevel` from total pending
notifications divided by total swarm count. Fix: compute per-swarm-pair
conflict level — count notifications between the specific source and
target swarms.

### C8: Conflict notifications go to wrong swarm

`processResourceClaim()` creates one notification for the existing
claimer but not for the new claimer. Fix: create notifications for both
swarms in the contention pair so both sides are aware of the conflict.

## Execution order

| Phase | Issue | Findings | Scale | Dependencies |
|-------|-------|----------|-------|-------------|
| 0 | Verify | C5, C10, C15 | S | None |
| 1 | #589 | C11 | M | None |
| 2 | #581 | C3, C25 | S | Phase 1 (SwarmContext may move into runtime) |
| 3 | #583 | C4 | XS | Phase 1 (ProvisioningReasoner context depends on topology state access) |
| 4 | #587 | C7 | S | Phase 1 (CoordinationBus is used by MultiSwarmRuntime) |
| 5 | #582 | C10 | S | Phase 0 (verify fix first), Phase 1 |
| 6 | #584 | C12 | S | Phase 1 (GraduatedTopology convenience ctor removed) |
| 7 | #585 | C18, C19 | M | Phase 1 (HiveTopology adapter may become per-runtime) |
| 8 | #586 | C5, C15 | M | Phase 0 (verify), Phase 1 (state in runtime) |
| 9 | #588 | C6, C8, C16, C17 | M | Phase 1 (escalation/conflict state in runtime) |

## Testing strategy

All fixes are tested with plain JUnit 5 + Mockito (no Quarkus runtime).
Each phase gets its own test class or test methods added to existing test
classes. Concurrency fixes (#581, #587) get multi-threaded stress tests
using `ExecutorService` + `CountDownLatch`.

The definition of done from #571: "Two cases configured on one topology
instance keep separate state" — this is verified by Phase 1 tests
directly.

## References

- casehubio/agency#571 — parent epic
- casehubio/agency#581–#589 — child issues
- casehubio/agency#556 — audit epic
- CoordinationTopology.java — topology SPI with TopologyRuntime return
- MultiSwarmTopology.java — worst-case per-case state contamination
- SwarmContext.java — volatile compound update bugs
- CoordinationBus.java — subscription handle fix
- GraduationState.java — floor/ceiling inversion
- HivePatternAdapter.java — feedback parsing
- BridgedRoleState.java — synchronization gap
- HeuristicConflictMediator.java, LlmConflictMediator.java — mediator bugs
