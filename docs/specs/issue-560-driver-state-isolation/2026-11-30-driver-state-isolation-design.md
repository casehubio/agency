# Driver State Isolation Design

**Issue:** casehubio/agency#560
**Epic:** casehubio/agency#556 (repository audit)
**Date:** 2026-11-30

## Problem

Execution drivers, routing strategies and the choreographed event queue hold per-run state in instance fields while being reused across runs, nested compositions and concurrent executions. Six confirmed findings:

| ID | Summary | Root cause |
|----|---------|------------|
| A7 | Concurrent/nested runs interleave, `cancel()` kills both | `AbstractExecutionDriver` holds per-run state in instance fields; `CancellableBackend` wraps a single driver instance |
| A8 | `SequentialRouting` index never resets — fails from 2nd invocation | `AtomicInteger index` is an instance field, never cleared |
| A9 | `ChoreographedDriver` without an `EventSource` busy-loops; event queue leaks across runs | `eventQueue` is an instance field; `awaitEvents()` is skipped when `eventSource == null` |
| A10 | Cancel enqueues wake-up before setting flag — extra iteration | `cancel()` calls `eventQueue.add()` then `super.cancel()` |
| A18 | Parallel and Voting dispatch sequentially | `dispatchAgents()` iterates with `await().indefinitely()` in a for loop |
| A25 | Nested `ComposedAgent` loses the outer invoker; cancel does not propagate | `invokeComposed()` creates a fresh `defaultInvoker()` |

## Design

### RunContext — per-run state container

A new package-private `RunContext` class holds all mutable per-execution state. `AbstractExecutionDriver.execute()` creates a fresh `RunContext` per call and passes it through the loop.

```java
class RunContext {
    final Map<AgentRef, Integer> activationCounts = new HashMap<>();
    final Map<AgentRef, Integer> consecutiveIdleCounts = new HashMap<>();
    AggregationResult lastAggregationResult;
    String lastJudgmentFeedback;
    final Instant executionStart = Instant.now();
    int iterationCount;
    volatile boolean cancelled;
    final AtomicReference<ExecutionState> currentState =
        new AtomicReference<>(new ExecutionState.Idle());
}
```

`AbstractExecutionDriver` becomes stateless — the only instance field is the immutable `invoker`. All helper methods (`executeIteration`, `dispatchAgents`, `invokeAgent`, `transition`, notification methods) receive `RunContext` as a parameter.

#### Driver cancellation

`cancel()` on `CancellableBackend` sets `cancelled = true` on the active `RunContext`. Since each `execute()` creates its own `RunContext`, concurrent executions have independent cancellation. If no execution is active, `cancel()` is a no-op.

`CancellableBackend` gains a `volatile RunContext activeRun` field set at the start of `execute()` and cleared at the end. `cancel()` reads this field and sets the flag on it. `state()` also delegates to the active `RunContext` — `ExecutionDriver.state()` takes no parameters, so the same `activeRun` field bridges the gap.

### SequentialRouting index (A8)

`SequentialRouting` becomes stateless. The routing index moves into `RoutingContext`, which gains an `iteration()` accessor. The driver passes the current iteration count from `RunContext` when constructing the routing context. `SequentialRouting.route()` reads `context.iteration()` to pick the candidate, instead of maintaining its own counter.

`RoundRobinRouting` already uses modular arithmetic and wraps correctly, but it too moves to reading `context.iteration()` for consistency and to avoid the shared `AtomicInteger` on concurrent runs.

### ChoreographedDriver event queue (A9, A10)

The `LinkedBlockingQueue<DriverEvent>` moves from `ChoreographedDriver`'s instance fields into `RunContext`. Each execution gets a fresh queue.

**Without EventSource:** `runLoop()` calls `eventQueue.take()` (blocking) instead of skipping. The driver is dormant until `signal()` is called.

**signal()** posts to the active `RunContext`'s queue. If no execution is active, the event is discarded (logged at DEBUG).

**Cancel ordering (A10):** `cancel()` sets the flag first, then enqueues the wake-up event. The loop checks `isCancelled()` after `take()` returns.

### Concurrent dispatch (A18)

`dispatchAgents()` gains two paths based on `PatternType`:

- **PARALLEL, VOTING, SWARM:** Collect activation decisions sequentially (they read `RunContext` state), then dispatch all activated agents concurrently via `Uni.join().all().andCollectFailures()`. Results are collected as a list.
- **SEQUENCE, SUPERVISOR, LOOP, CONDITIONAL, HTN, DEBATE:** Sequential dispatch as today.

The pattern type is available from `model.patternType()`.

### Nested ComposedAgent (A25)

`AgentInvoker.invokeComposed()` changes:

1. **Passes the current invoker** to the nested driver instead of creating `defaultInvoker()`. This preserves the fallback chain.
2. **Propagates cancellation:** The nested execution's `RunContext` is linked to the outer one — when the outer `RunContext.cancelled` is set, the nested one is too. Implementation: `RunContext` accepts an optional parent; `isCancelled()` checks both.
3. **Removes string-prefix matching** in `withFallback()`. The fallback condition becomes a status check — `AgentResultStatus` gains an `UNSUPPORTED` variant. The primary invoker returns `UNSUPPORTED` status when it doesn't handle an `AgentRef` variant, and `withFallback()` checks `result.status() == UNSUPPORTED` instead of `result.output().startsWith("Unsupported AgentRef")`.

## API changes

- `RoutingContext` gains an `iteration` field (record component addition). The existing 3-arg constructor is preserved as a secondary constructor that defaults `iteration` to 0, so existing `RoutingStrategy` implementations that construct `RoutingContext` directly continue to compile.
- `AgentResultStatus` gains an `UNSUPPORTED` variant (enum addition — source-compatible).

## What doesn't change

- `ExecutionModel` record shape — unchanged
- `ExecutionBackend` interface — unchanged
- `RoutingStrategy`, `AggregationStrategy`, `TerminationCondition`, `ActivationRule` interfaces — unchanged (consumers receive context objects; they don't construct them)
- Pattern builders — unchanged
- `ExecutionDriver` interface — unchanged

## Acceptance Criteria

Per the issue:

- An `ExecutionModel` can be executed twice, concurrently, and as a nested `ComposedAgent`, with independent state and independent cancellation
- A `ChoreographedDriver` with no `EventSource` waits for `signal()` instead of spinning
- Parallel and voting patterns dispatch their agents concurrently
- Every finding is fixed with a regression test that fails before the fix
- `mvn --batch-mode install` is green

## References

- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/AbstractExecutionDriver.java` — primary state-sharing problem
- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/CancellableBackend.java` — single-driver wrapper
- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/ChoreographedDriver.java` — event queue and busy-loop
- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/AgentInvoker.java` — nested invoker and string-prefix fallback
- `agency-core/src/main/java/io/casehub/agency/orchestration/routing/SequentialRouting.java` — index never resets
- `agency-core/src/main/java/io/casehub/agency/orchestration/routing/RoundRobinRouting.java` — shared AtomicInteger
- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/OrchestratedDriver.java` — inherits parent state problems
- casehubio/agency#560 — issue
- casehubio/agency#556 — parent epic
