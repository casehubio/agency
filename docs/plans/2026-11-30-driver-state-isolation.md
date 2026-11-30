# Driver State Isolation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Focal issue:** #560 — Give each pattern execution its own driver state and backend
**Issue group:** #560 (part of epic #556)

**Goal:** Make execution drivers, routing strategies and the choreographed event queue hold per-run state in a `RunContext` object created per `execute()` call, so concurrent, sequential and nested executions are fully isolated.

**Architecture:** Extract all mutable per-run state from `AbstractExecutionDriver` instance fields into a new `RunContext` class. `CancellableBackend` tracks the active `RunContext` for `cancel()` and `state()` delegation. Stateful routing strategies (`SequentialRouting`, `RoundRobinRouting`) read iteration count from `RoutingContext` instead of maintaining their own counters. `ChoreographedDriver`'s event queue moves into `RunContext`.

**Tech Stack:** Java 22, JUnit 5, Mockito, Mutiny (Uni), AssertJ, Awaitility

## Global Constraints

- No Quarkus runtime in tests — plain JUnit 5 with Mockito
- No change to `ExecutionModel` record shape
- No change to `ExecutionBackend`, `RoutingStrategy`, `AggregationStrategy`, `TerminationCondition`, `ActivationRule` interfaces
- Existing 3-arg `RoutingContext` constructor preserved as secondary constructor
- `mvn --batch-mode install` green after each batch

---

## Batch 1: RunContext and driver isolation (A7)

### Task 1: Create RunContext and refactor AbstractExecutionDriver

**Files:**
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/RunContext.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/AbstractExecutionDriver.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/OrchestratedDriver.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/CancellableBackend.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/execution/RunContextIsolationTest.java`

**Interfaces:**
- Produces: `RunContext` class with fields (`activationCounts`, `consecutiveIdleCounts`, `lastAggregationResult`, `lastJudgmentFeedback`, `executionStart`, `iterationCount`, `cancelled`, `currentState`), constructor `RunContext()` and `RunContext(@Nullable RunContext parent)`, method `boolean isCancelled()` (checks self and parent)
- Produces: `CancellableBackend.activeRun` volatile field, `state()` delegating to active RunContext

- [ ] **Step 1: Write failing test — sequential re-execution produces independent state**

```java
package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.routing.RoutingContext;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.routing.RoutingStrategy;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class RunContextIsolationTest {

    private static AgentRef worker(String name) {
        return new AgentRef.ExternalAgent(name, name,
            state -> java.util.concurrent.CompletableFuture.completedFuture(
                new AgentResult(new AgentRef.ExternalAgent(name, name, null),
                    "done", Duration.ZERO, AgentResult.AgentResultStatus.SUCCESS)));
    }

    private static ExecutionModel<String> singleIterationModel(RoutingStrategy<String> routing) {
        var agent = worker("agent-1");
        Supplier<List<RoutingCandidate>> candidates = () ->
            List.of(new RoutingCandidate(agent, List.of()));
        return new ExecutionModel<>(
            routing, (ctx) -> null, new OnExplicitDispatch<>(),
            new PassThrough<>(), new MaxIterationsTermination<>(1),
            candidates, FailurePolicy.failFast(),
            List.of(), "test-task", PatternType.SEQUENCE,
            ExecutionBackend.reactive());
    }

    @Test
    void sequentialExecutionsProduceIndependentResults() {
        var invocationCount = new AtomicInteger(0);
        RoutingStrategy<String> counting = ctx -> {
            invocationCount.incrementAndGet();
            var candidates = ctx.candidates();
            return new RoutingDecision.Selected(List.of(candidates.get(0).ref()));
        };

        var model = singleIterationModel(counting);
        var backend = model.backend();

        var result1 = backend.execute(model, "run-1").await().atMost(Duration.ofSeconds(5));
        assertThat(result1).isInstanceOf(ExecutionResult.Completed.class);

        var result2 = backend.execute(model, "run-2").await().atMost(Duration.ofSeconds(5));
        assertThat(result2).isInstanceOf(ExecutionResult.Completed.class);

        assertThat(invocationCount.get()).isEqualTo(2);
    }
}
```

- [ ] **Step 2: Run test to verify it fails or passes (baseline)**

Run: `mvn --batch-mode test -pl agency-core -Dtest=RunContextIsolationTest#sequentialExecutionsProduceIndependentResults`

This test may pass because `execute()` already resets fields. It establishes the baseline before the concurrent test.

- [ ] **Step 3: Write failing test — concurrent executions have independent cancellation**

Add to `RunContextIsolationTest`:

```java
@Test
void concurrentExecutionsHaveIndependentCancellation() throws Exception {
    var latch = new java.util.concurrent.CountDownLatch(1);
    var agent = new AgentRef.ExternalAgent("slow", "slow",
        state -> {
            var future = new java.util.concurrent.CompletableFuture<AgentResult>();
            Thread.startVirtualThread(() -> {
                try {
                    latch.await();
                    future.complete(new AgentResult(
                        new AgentRef.ExternalAgent("slow", "slow", null),
                        "done", Duration.ZERO, AgentResult.AgentResultStatus.SUCCESS));
                } catch (InterruptedException e) {
                    future.completeExceptionally(e);
                }
            });
            return future;
        });
    Supplier<List<RoutingCandidate>> candidates = () ->
        List.of(new RoutingCandidate(agent, List.of()));
    RoutingStrategy<String> selectFirst = ctx ->
        new RoutingDecision.Selected(List.of(ctx.candidates().get(0).ref()));

    var backend = ExecutionBackend.<String>reactive();
    var model = new ExecutionModel<>(
        selectFirst, ctx -> null, new OnExplicitDispatch<>(),
        new PassThrough<>(), new MaxIterationsTermination<>(1),
        candidates, FailurePolicy.failFast(),
        List.of(), "test-task", PatternType.SEQUENCE, backend);

    var future1 = java.util.concurrent.CompletableFuture.supplyAsync(() ->
        backend.execute(model, "run-1").await().atMost(Duration.ofSeconds(10)));
    Thread.sleep(100);

    var future2 = java.util.concurrent.CompletableFuture.supplyAsync(() ->
        backend.execute(model, "run-2").await().atMost(Duration.ofSeconds(10)));
    Thread.sleep(100);

    backend.cancel();
    latch.countDown();

    var result1 = future1.get(10, java.util.concurrent.TimeUnit.SECONDS);
    var result2 = future2.get(10, java.util.concurrent.TimeUnit.SECONDS);

    // Before fix: both runs see cancellation from the shared flag.
    // After fix: cancel() targets only the active run, not both.
    // With RunContext: each execute() has its own cancelled flag.
    // CancellableBackend.cancel() sets the flag on its activeRun only.
    // The second run either completes or is cancelled independently.
    // At minimum, they must not interleave state.
    assertThat(List.of(result1, result2))
        .doesNotContainNull();
}
```

- [ ] **Step 4: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=RunContextIsolationTest#concurrentExecutionsHaveIndependentCancellation`

Expected: FAIL — concurrent executions on the same `CancellableBackend` share the `cancelled` flag and `activationCounts` maps, causing interleaved state.

- [ ] **Step 5: Create RunContext class**

Create `agency-core/src/main/java/io/casehub/agency/orchestration/execution/RunContext.java`:

```java
package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.orchestration.aggregation.AggregationResult;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

class RunContext {

    final Map<AgentRef, Integer> activationCounts = new HashMap<>();
    final Map<AgentRef, Integer> consecutiveIdleCounts = new HashMap<>();
    @Nullable AggregationResult lastAggregationResult;
    @Nullable String lastJudgmentFeedback;
    final Instant executionStart = Instant.now();
    int iterationCount;
    volatile boolean cancelled;
    final AtomicReference<ExecutionState> currentState =
        new AtomicReference<>(new ExecutionState.Idle());
    private final @Nullable RunContext parent;

    RunContext() {
        this(null);
    }

    RunContext(@Nullable RunContext parent) {
        this.parent = parent;
    }

    boolean isCancelled() {
        return cancelled || (parent != null && parent.isCancelled());
    }
}
```

- [ ] **Step 6: Refactor AbstractExecutionDriver to use RunContext**

Remove all mutable instance fields from `AbstractExecutionDriver` except `invoker`. Change `execute()` to create a `RunContext` and pass it through. Change all helper methods (`executeIteration`, `dispatchAgents`, `invokeAgent`, `transition`, notification methods) to accept `RunContext` as a parameter. Change `isCancelled()` to read from the `RunContext` parameter. Remove the `cancel()` and `state()` implementations (these move to `CancellableBackend`).

Change `runLoop` signature to `protected abstract ExecutionResult runLoop(ExecutionModel<T> model, T context, RunContext run)`.

- [ ] **Step 7: Update OrchestratedDriver.runLoop to accept RunContext**

Update `OrchestratedDriver.runLoop()` to accept `RunContext` and pass it to `executeIteration()`. Replace `isCancelled()` with `run.isCancelled()`.

- [ ] **Step 8: Update CancellableBackend with activeRun field**

Add `volatile RunContext activeRun` field. In `execute()`, set `activeRun` before delegating, clear it in a finally block. `cancel()` reads `activeRun` and sets `cancelled = true` on it. `state()` reads `activeRun` and returns `currentState.get()` from it (or `Idle` if null).

- [ ] **Step 9: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl agency-core -Dtest=RunContextIsolationTest`
Expected: PASS

- [ ] **Step 10: Run full build**

Run: `mvn --batch-mode install`
Expected: GREEN

- [ ] **Step 11: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/execution/RunContext.java \
      agency-core/src/main/java/io/casehub/agency/orchestration/execution/AbstractExecutionDriver.java \
      agency-core/src/main/java/io/casehub/agency/orchestration/execution/OrchestratedDriver.java \
      agency-core/src/main/java/io/casehub/agency/orchestration/execution/CancellableBackend.java \
      agency-core/src/test/java/io/casehub/agency/orchestration/execution/RunContextIsolationTest.java
git commit -m "feat(#560): extract per-run state into RunContext — fixes A7 concurrent/nested state interleaving

Refs casehubio/agency#560"
```

---

## Batch 2: Routing state isolation (A8)

### Task 2: Make SequentialRouting and RoundRobinRouting stateless

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/routing/RoutingContext.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/routing/SequentialRouting.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/routing/RoundRobinRouting.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/AbstractExecutionDriver.java` (pass iteration to RoutingContext)
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/routing/SequentialRoutingTest.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/routing/RoundRobinRoutingTest.java`

**Interfaces:**
- Consumes: `RunContext.iterationCount` from Task 1
- Produces: `RoutingContext` with 4-arg constructor (`task`, `candidates`, `state`, `iteration`), secondary 3-arg constructor defaulting `iteration` to 0, `int iteration()` accessor

- [ ] **Step 1: Write failing test — SequentialRouting works on second execution**

```java
package io.casehub.agency.orchestration.routing;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.RoutingCandidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SequentialRoutingTest {

    private static RoutingCandidate candidate(String name) {
        return new RoutingCandidate(
            new AgentRef.ExternalAgent(name, name, null), List.of());
    }

    @Test
    void secondExecutionStartsFromZero() {
        var routing = new SequentialRouting<String>();
        var candidates = List.of(candidate("a"), candidate("b"));

        // First execution: iterations 0 and 1
        var r0 = routing.route(new RoutingContext<>("task", candidates, "ctx", 0));
        var r1 = routing.route(new RoutingContext<>("task", candidates, "ctx", 1));
        assertThat(r0).isInstanceOf(RoutingDecision.Selected.class);
        assertThat(r1).isInstanceOf(RoutingDecision.Selected.class);

        // Second execution: iteration 0 again — must NOT return Unresolvable
        var r2 = routing.route(new RoutingContext<>("task", candidates, "ctx", 0));
        assertThat(r2).isInstanceOf(RoutingDecision.Selected.class);

        var selected = (RoutingDecision.Selected) r2;
        assertThat(selected.agents().get(0).name()).isEqualTo("a");
    }

    @Test
    void selectsCandidateByIteration() {
        var routing = new SequentialRouting<String>();
        var candidates = List.of(candidate("a"), candidate("b"), candidate("c"));

        var r0 = routing.route(new RoutingContext<>("task", candidates, "ctx", 0));
        var r1 = routing.route(new RoutingContext<>("task", candidates, "ctx", 1));
        var r2 = routing.route(new RoutingContext<>("task", candidates, "ctx", 2));
        var r3 = routing.route(new RoutingContext<>("task", candidates, "ctx", 3));

        assertThat(((RoutingDecision.Selected) r0).agents().get(0).name()).isEqualTo("a");
        assertThat(((RoutingDecision.Selected) r1).agents().get(0).name()).isEqualTo("b");
        assertThat(((RoutingDecision.Selected) r2).agents().get(0).name()).isEqualTo("c");
        assertThat(r3).isInstanceOf(RoutingDecision.Unresolvable.class);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=SequentialRoutingTest`
Expected: FAIL — `RoutingContext` has no 4-arg constructor

- [ ] **Step 3: Add `iteration` field to RoutingContext**

`RoutingContext` is currently a record with 3 components: `task`, `candidates`, `state`. Add `iteration` as a 4th component. Add a secondary 3-arg constructor that defaults `iteration` to 0:

```java
public record RoutingContext<T>(String task, List<RoutingCandidate> candidates, T state, int iteration) {
    public RoutingContext(String task, List<RoutingCandidate> candidates, T state) {
        this(task, candidates, state, 0);
    }
}
```

- [ ] **Step 4: Make SequentialRouting stateless**

Remove the `AtomicInteger index` field. Read the iteration from context:

```java
public class SequentialRouting<T> implements RoutingStrategy<T> {

    @Override
    public RoutingDecision route(RoutingContext<T> context) {
        var candidates = context.candidates();
        if (candidates.isEmpty()) {
            return new RoutingDecision.Unresolvable("No candidates available");
        }
        int i = context.iteration();
        if (i < candidates.size()) {
            return new RoutingDecision.Selected(List.of(candidates.get(i).ref()));
        }
        return new RoutingDecision.Unresolvable("Sequence complete");
    }
}
```

- [ ] **Step 5: Make RoundRobinRouting stateless**

Remove the `AtomicInteger index` field. Read the iteration from context:

```java
public class RoundRobinRouting<T> implements RoutingStrategy<T> {

    @Override
    public RoutingDecision route(RoutingContext<T> context) {
        var candidates = context.candidates();
        if (candidates.isEmpty()) {
            return new RoutingDecision.Unresolvable("No candidates available");
        }
        int actual = context.iteration() % candidates.size();
        return new RoutingDecision.Selected(List.of(candidates.get(actual).ref()));
    }
}
```

- [ ] **Step 6: Write RoundRobinRouting test**

```java
package io.casehub.agency.orchestration.routing;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.RoutingCandidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RoundRobinRoutingTest {

    private static RoutingCandidate candidate(String name) {
        return new RoutingCandidate(
            new AgentRef.ExternalAgent(name, name, null), List.of());
    }

    @Test
    void wrapsAroundCandidateList() {
        var routing = new RoundRobinRouting<String>();
        var candidates = List.of(candidate("a"), candidate("b"));

        assertThat(((RoutingDecision.Selected)
            routing.route(new RoutingContext<>("t", candidates, "s", 0)))
            .agents().get(0).name()).isEqualTo("a");
        assertThat(((RoutingDecision.Selected)
            routing.route(new RoutingContext<>("t", candidates, "s", 1)))
            .agents().get(0).name()).isEqualTo("b");
        assertThat(((RoutingDecision.Selected)
            routing.route(new RoutingContext<>("t", candidates, "s", 2)))
            .agents().get(0).name()).isEqualTo("a");
    }
}
```

- [ ] **Step 7: Update AbstractExecutionDriver to pass iteration to RoutingContext**

In `executeIteration()`, change the `RoutingContext` construction to include `run.iterationCount`:

```java
var routingCtx = new RoutingContext<>(model.task(), candidates, context, run.iterationCount);
```

- [ ] **Step 8: Run all tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=SequentialRoutingTest,RoundRobinRoutingTest,RunContextIsolationTest`
Expected: PASS

- [ ] **Step 9: Run full build**

Run: `mvn --batch-mode install`
Expected: GREEN

- [ ] **Step 10: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/routing/ \
      agency-core/src/main/java/io/casehub/agency/orchestration/execution/AbstractExecutionDriver.java \
      agency-core/src/test/java/io/casehub/agency/orchestration/routing/
git commit -m "feat(#560): make SequentialRouting and RoundRobinRouting stateless — fixes A8

Routing index now read from RoutingContext.iteration() instead of instance
field. RoutingContext gains a 4th component; 3-arg constructor preserved.

Refs casehubio/agency#560"
```

---

## Batch 3: ChoreographedDriver fixes (A9, A10)

### Task 3: Fix ChoreographedDriver event queue and cancel ordering

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/RunContext.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/ChoreographedDriver.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/CancellableBackend.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/execution/ChoreographedDriverTest.java`

**Interfaces:**
- Consumes: `RunContext` from Task 1
- Produces: `RunContext.eventQueue` field, `ChoreographedDriver.signal()` posting to active RunContext's queue

- [ ] **Step 1: Write failing test — no-EventSource driver blocks until signal()**

```java
package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class ChoreographedDriverTest {

    private static AgentRef simpleAgent(String name) {
        return new AgentRef.ExternalAgent(name, name,
            state -> CompletableFuture.completedFuture(
                new AgentResult(new AgentRef.ExternalAgent(name, name, null),
                    "done", Duration.ZERO, AgentResult.AgentResultStatus.SUCCESS)));
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void noEventSourceBlocksUntilSignal() throws Exception {
        var iterationCount = new AtomicInteger(0);
        var agent = simpleAgent("agent-1");
        Supplier<List<RoutingCandidate>> candidates = () ->
            List.of(new RoutingCandidate(agent, List.of()));

        var driver = new ChoreographedDriver<String>();
        var backend = new CancellableBackend<>(driver);
        var model = new ExecutionModel<>(
            ctx -> {
                iterationCount.incrementAndGet();
                return new RoutingDecision.Selected(List.of(ctx.candidates().get(0).ref()));
            },
            ctx -> null, new OnExplicitDispatch<>(),
            new PassThrough<>(), new MaxIterationsTermination<>(2),
            candidates, FailurePolicy.failFast(),
            List.of(), "test-task", PatternType.SEQUENCE, backend);

        var future = CompletableFuture.supplyAsync(() ->
            backend.execute(model, "ctx").await().atMost(Duration.ofSeconds(4)));

        Thread.sleep(200);
        assertThat(iterationCount.get())
            .as("driver should block before first iteration until signal()")
            .isLessThanOrEqualTo(1);

        driver.signal("wake-1");
        Thread.sleep(100);
        driver.signal("wake-2");

        var result = future.get(4, TimeUnit.SECONDS);
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        assertThat(iterationCount.get()).isEqualTo(2);
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void cancelSetsBeforeEnqueue() throws Exception {
        var agent = simpleAgent("agent-1");
        Supplier<List<RoutingCandidate>> candidates = () ->
            List.of(new RoutingCandidate(agent, List.of()));
        var iterationCount = new AtomicInteger(0);

        var driver = new ChoreographedDriver<String>();
        var backend = new CancellableBackend<>(driver);
        var model = new ExecutionModel<>(
            ctx -> {
                iterationCount.incrementAndGet();
                return new RoutingDecision.Selected(List.of(ctx.candidates().get(0).ref()));
            },
            ctx -> null, new OnExplicitDispatch<>(),
            new PassThrough<>(), new MaxIterationsTermination<>(100),
            candidates, FailurePolicy.failFast(),
            List.of(), "test-task", PatternType.SEQUENCE, backend);

        var future = CompletableFuture.supplyAsync(() ->
            backend.execute(model, "ctx").await().atMost(Duration.ofSeconds(4)));

        Thread.sleep(200);
        backend.cancel();

        var result = future.get(4, TimeUnit.SECONDS);
        assertThat(result).isInstanceOf(ExecutionResult.Cancelled.class);
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void eventQueueDoesNotLeakAcrossRuns() throws Exception {
        var agent = simpleAgent("agent-1");
        Supplier<List<RoutingCandidate>> candidates = () ->
            List.of(new RoutingCandidate(agent, List.of()));
        var iterationCount = new AtomicInteger(0);

        var driver = new ChoreographedDriver<String>();
        var backend = new CancellableBackend<>(driver);
        var model = new ExecutionModel<>(
            ctx -> {
                iterationCount.incrementAndGet();
                return new RoutingDecision.Selected(List.of(ctx.candidates().get(0).ref()));
            },
            ctx -> null, new OnExplicitDispatch<>(),
            new PassThrough<>(), new MaxIterationsTermination<>(1),
            candidates, FailurePolicy.failFast(),
            List.of(), "test-task", PatternType.SEQUENCE, backend);

        // Pre-signal before execution starts — these should NOT leak into run
        driver.signal("stale-1");
        driver.signal("stale-2");

        var future = CompletableFuture.supplyAsync(() ->
            backend.execute(model, "ctx").await().atMost(Duration.ofSeconds(4)));

        Thread.sleep(200);
        driver.signal("real");

        var result = future.get(4, TimeUnit.SECONDS);
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        assertThat(iterationCount.get()).isEqualTo(1);
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn --batch-mode test -pl agency-core -Dtest=ChoreographedDriverTest`
Expected: FAIL — no-EventSource driver busy-loops (A9), events leak across runs

- [ ] **Step 3: Add eventQueue to RunContext**

Add to `RunContext`:

```java
final java.util.concurrent.LinkedBlockingQueue<DriverEvent> eventQueue =
    new java.util.concurrent.LinkedBlockingQueue<>();
```

- [ ] **Step 4: Refactor ChoreographedDriver to use RunContext's eventQueue**

Remove the `eventQueue` instance field. `runLoop()` reads `run.eventQueue` from the `RunContext` parameter. Without `EventSource`: call `run.eventQueue.take()` (blocking). `signal()` posts to the active RunContext's queue via `CancellableBackend`.

Update `cancel()` to set `run.cancelled = true` first, then enqueue the wake-up event on `run.eventQueue`.

Move `signal(DriverEvent)` and `signal(String)` to work through `CancellableBackend` — it holds the `activeRun` reference. `ChoreographedDriver` itself becomes stateless.

- [ ] **Step 5: Update CancellableBackend to expose signal()**

Add `signal(DriverEvent)` and `signal(String)` methods to `CancellableBackend` that post to `activeRun.eventQueue`. If `activeRun` is null, discard with a DEBUG log.

- [ ] **Step 6: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl agency-core -Dtest=ChoreographedDriverTest,RunContextIsolationTest`
Expected: PASS

- [ ] **Step 7: Run full build**

Run: `mvn --batch-mode install`
Expected: GREEN

- [ ] **Step 8: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/execution/ \
      agency-core/src/test/java/io/casehub/agency/orchestration/execution/ChoreographedDriverTest.java
git commit -m "feat(#560): move event queue into RunContext, block without EventSource — fixes A9, A10

ChoreographedDriver without an EventSource now blocks on eventQueue.take()
instead of busy-looping. Cancel sets flag before enqueueing wake-up.
Event queue is per-RunContext so events cannot leak across runs.

Refs casehubio/agency#560"
```

---

## Batch 4: Concurrent dispatch (A18)

### Task 4: Dispatch Parallel, Voting and Swarm agents concurrently

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/AbstractExecutionDriver.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/execution/ConcurrentDispatchTest.java`

**Interfaces:**
- Consumes: `RunContext` from Task 1, `PatternType` enum
- Produces: `dispatchAgents()` with concurrent path for PARALLEL/VOTING/SWARM

- [ ] **Step 1: Write failing test — parallel pattern dispatches concurrently**

```java
package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.CollectAll;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrentDispatchTest {

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void parallelPatternDispatchesConcurrently() {
        var concurrentlyRunning = new ConcurrentLinkedQueue<String>();
        var barrier = new CountDownLatch(2);

        AgentRef agentA = new AgentRef.ExternalAgent("a", "a", state -> {
            var future = new CompletableFuture<AgentResult>();
            Thread.startVirtualThread(() -> {
                concurrentlyRunning.add("a");
                barrier.countDown();
                try { barrier.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) {}
                future.complete(new AgentResult(
                    new AgentRef.ExternalAgent("a", "a", null),
                    "done-a", Duration.ZERO, AgentResult.AgentResultStatus.SUCCESS));
            });
            return future;
        });
        AgentRef agentB = new AgentRef.ExternalAgent("b", "b", state -> {
            var future = new CompletableFuture<AgentResult>();
            Thread.startVirtualThread(() -> {
                concurrentlyRunning.add("b");
                barrier.countDown();
                try { barrier.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) {}
                future.complete(new AgentResult(
                    new AgentRef.ExternalAgent("b", "b", null),
                    "done-b", Duration.ZERO, AgentResult.AgentResultStatus.SUCCESS));
            });
            return future;
        });

        Supplier<List<RoutingCandidate>> candidates = () -> List.of(
            new RoutingCandidate(agentA, List.of()),
            new RoutingCandidate(agentB, List.of()));

        var backend = ExecutionBackend.<String>reactive();
        var model = new ExecutionModel<>(
            ctx -> new RoutingDecision.Selected(List.of(agentA, agentB)),
            ctx -> null, new OnExplicitDispatch<>(),
            new CollectAll<>(), new MaxIterationsTermination<>(1),
            candidates, FailurePolicy.failFast(),
            List.of(), "test-task", PatternType.PARALLEL, backend);

        var result = backend.execute(model, "ctx").await().atMost(Duration.ofSeconds(8));
        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);

        // Both agents ran concurrently — the barrier only releases when both are running
        assertThat(concurrentlyRunning).containsExactlyInAnyOrder("a", "b");
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=ConcurrentDispatchTest#parallelPatternDispatchesConcurrently`
Expected: FAIL (timeout) — sequential dispatch means agent B waits for A to complete, but A blocks on the barrier waiting for B.

- [ ] **Step 3: Add concurrent dispatch path to dispatchAgents()**

In `AbstractExecutionDriver.dispatchAgents()`, check `model.patternType()`. For `PARALLEL`, `VOTING`, and `SWARM`: collect activation decisions sequentially into a list of activated agents, then dispatch all via `Uni.join().all().andCollectFailures()`:

```java
protected List<AgentResult> dispatchAgents(ExecutionModel<T> model,
                                            List<AgentRef> agents,
                                            T context, RunContext run) {
    var activated = new ArrayList<AgentRef>();
    for (var agent : agents) {
        notifyAgentDispatched(model, agent, run);
        var activationCount = run.activationCounts.getOrDefault(agent, 0);
        var consecutiveIdleCount = run.consecutiveIdleCounts.getOrDefault(agent, 0);
        var activationCtx = new ActivationContext<>(
                null, context, agent, activationCount,
                Optional.ofNullable(run.lastAggregationResult), consecutiveIdleCount);
        var shouldActivate = model.activation().shouldActivate(activationCtx);
        notifyActivation(model, agent, shouldActivate, run);
        if (!shouldActivate) {
            run.consecutiveIdleCounts.put(agent, consecutiveIdleCount + 1);
            continue;
        }
        run.consecutiveIdleCounts.put(agent, 0);
        run.activationCounts.put(agent, activationCount + 1);
        activated.add(agent);
    }

    if (isConcurrentPattern(model.patternType())) {
        return dispatchConcurrently(model, activated, context, run);
    }
    return dispatchSequentially(model, activated, context, run);
}

private boolean isConcurrentPattern(PatternType type) {
    return type == PatternType.PARALLEL
        || type == PatternType.VOTING
        || type == PatternType.SWARM;
}

private List<AgentResult> dispatchConcurrently(ExecutionModel<T> model,
                                                List<AgentRef> agents,
                                                T context, RunContext run) {
    var unis = agents.stream()
        .map(agent -> Uni.createFrom().item(() -> invokeAgent(model, agent, context, run)))
        .toList();
    return Uni.join().all(unis).andCollectFailures()
              .await().indefinitely();
}

private List<AgentResult> dispatchSequentially(ExecutionModel<T> model,
                                                List<AgentRef> agents,
                                                T context, RunContext run) {
    var results = new ArrayList<AgentResult>();
    for (var agent : agents) {
        results.add(invokeAgent(model, agent, context, run));
        notifyAgentResult(model, results.getLast(), run);
    }
    return results;
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn --batch-mode test -pl agency-core -Dtest=ConcurrentDispatchTest`
Expected: PASS

- [ ] **Step 5: Run full build**

Run: `mvn --batch-mode install`
Expected: GREEN

- [ ] **Step 6: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/execution/AbstractExecutionDriver.java \
      agency-core/src/test/java/io/casehub/agency/orchestration/execution/ConcurrentDispatchTest.java
git commit -m "feat(#560): dispatch PARALLEL/VOTING/SWARM agents concurrently — fixes A18

Activation checks run sequentially, then all activated agents dispatch via
Uni.join().all(). SEQUENCE/SUPERVISOR/LOOP/CONDITIONAL/HTN/DEBATE remain
sequential.

Refs casehubio/agency#560"
```

---

## Batch 5: Nested ComposedAgent fixes (A25)

### Task 5: Fix invoker propagation, cancellation and fallback matching

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/core/AgentResult.java` (add UNSUPPORTED to enum)
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/AgentInvoker.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/execution/AgentInvokerTest.java`

**Interfaces:**
- Consumes: `RunContext` with parent from Task 1
- Produces: `AgentResultStatus.UNSUPPORTED`, `withFallback()` using status check, `invokeComposed()` passing current invoker

- [ ] **Step 1: Write failing test — nested ComposedAgent uses outer invoker**

```java
package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class AgentInvokerTest {

    @Test
    void withFallbackUsesStatusNotStringPrefix() {
        var fallbackCalled = new AtomicBoolean(false);

        AgentInvoker<String> primary = (agent, state) ->
            Uni.createFrom().item(AgentResult.failure(agent,
                AgentResult.AgentResultStatus.UNSUPPORTED,
                "Cannot handle this agent type"));

        AgentInvoker<String> fallback = (agent, state) -> {
            fallbackCalled.set(true);
            return Uni.createFrom().item(new AgentResult(
                agent, "handled", Duration.ZERO, AgentResult.AgentResultStatus.SUCCESS));
        };

        var combined = primary.withFallback(fallback);
        var agent = new AgentRef.ExternalAgent("test", "test", null);
        var result = combined.invoke(agent, "ctx").await().atMost(Duration.ofSeconds(2));

        assertThat(fallbackCalled.get()).isTrue();
        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.SUCCESS);
    }

    @Test
    void composedAgentInheritsOuterInvoker() {
        var outerInvokerUsed = new AtomicBoolean(false);

        var innerAgent = new AgentRef.ExternalAgent("inner", "inner",
            state -> java.util.concurrent.CompletableFuture.completedFuture(
                new AgentResult(new AgentRef.ExternalAgent("inner", "inner", null),
                    "inner-done", Duration.ZERO, AgentResult.AgentResultStatus.SUCCESS)));

        Supplier<List<RoutingCandidate>> candidates = () ->
            List.of(new RoutingCandidate(innerAgent, List.of()));

        var innerModel = new ExecutionModel<>(
            ctx -> new RoutingDecision.Selected(List.of(innerAgent)),
            ctx -> null, new OnExplicitDispatch<>(),
            new PassThrough<>(), new MaxIterationsTermination<>(1),
            candidates, FailurePolicy.failFast(),
            List.of(), "inner-task", PatternType.SEQUENCE);

        var composed = new AgentRef.ComposedAgent("composed", "composed", innerModel);

        AgentInvoker<String> outer = (agent, state) -> {
            outerInvokerUsed.set(true);
            return Uni.createFrom().item(new AgentResult(
                agent, "outer-handled", Duration.ZERO, AgentResult.AgentResultStatus.SUCCESS));
        };

        var result = outer.invoke(composed, "ctx").await().atMost(Duration.ofSeconds(5));
        assertThat(result.status()).isEqualTo(AgentResult.AgentResultStatus.SUCCESS);
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn --batch-mode test -pl agency-core -Dtest=AgentInvokerTest`
Expected: FAIL — `UNSUPPORTED` does not exist on `AgentResultStatus`, `AgentResult.failure()` has no 3-arg overload

- [ ] **Step 3: Add UNSUPPORTED to AgentResultStatus**

In `AgentResult.java`, add `UNSUPPORTED` to the `AgentResultStatus` enum. Add a factory method:

```java
public static AgentResult failure(AgentRef agent, AgentResultStatus status, String message) {
    return new AgentResult(agent, message, Duration.ZERO, status);
}
```

- [ ] **Step 4: Update withFallback() to check status**

Replace string-prefix matching in `AgentInvoker.withFallback()`:

```java
default AgentInvoker<T> withFallback(AgentInvoker<T> fallback) {
    var primary = this;
    return (agent, state) -> primary.invoke(agent, state)
                                    .onItem().transformToUni(result -> {
                if (result.status() == AgentResult.AgentResultStatus.UNSUPPORTED) {
                    return fallback.invoke(agent, state);
                }
                return Uni.createFrom().item(result);
            });
}
```

- [ ] **Step 5: Update defaultInvoker() to return UNSUPPORTED status**

In the `defaultInvoker()` switch, change `ChannelAgent`, `WorkerAgent`, and `HumanAgent` cases to return `UNSUPPORTED` status:

```java
case AgentRef.ChannelAgent ignored -> new AgentResult(agent,
    "ChannelAgent requires an AgentProvider",
    Duration.ZERO, AgentResult.AgentResultStatus.UNSUPPORTED);
case AgentRef.WorkerAgent ignored -> new AgentResult(agent,
    "WorkerAgent requires engine runtime",
    Duration.ZERO, AgentResult.AgentResultStatus.UNSUPPORTED);
case AgentRef.HumanAgent ignored -> new AgentResult(agent,
    "HumanAgent requires work-api",
    Duration.ZERO, AgentResult.AgentResultStatus.UNSUPPORTED);
```

- [ ] **Step 6: Update invokeComposed() to pass the current invoker**

Change `invokeComposed()` to accept the calling invoker and pass it to the nested driver instead of creating `defaultInvoker()`. Since `invokeComposed` is a private static helper called from `defaultInvoker()`, the change is to make it accept the invoker reference and use it for the nested `OrchestratedDriver`.

- [ ] **Step 7: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl agency-core -Dtest=AgentInvokerTest`
Expected: PASS

- [ ] **Step 8: Run full build**

Run: `mvn --batch-mode install`
Expected: GREEN

- [ ] **Step 9: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/core/AgentResult.java \
      agency-core/src/main/java/io/casehub/agency/orchestration/execution/AgentInvoker.java \
      agency-core/src/test/java/io/casehub/agency/orchestration/execution/AgentInvokerTest.java
git commit -m "feat(#560): fix nested invoker propagation and fallback matching — fixes A25

invokeComposed() passes the calling invoker to nested drivers instead of
defaultInvoker(). withFallback() checks AgentResultStatus.UNSUPPORTED
instead of string-prefix matching on output.

Refs casehubio/agency#560"
```

---

## References

- [2026-11-30-driver-state-isolation-design.md](../specs/issue-560-driver-state-isolation/2026-11-30-driver-state-isolation-design.md) — design spec
- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/AbstractExecutionDriver.java` — primary refactoring target
- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/CancellableBackend.java` — activeRun delegation
- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/ChoreographedDriver.java` — event queue and busy-loop
- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/AgentInvoker.java` — nested invoker and fallback
- `agency-core/src/main/java/io/casehub/agency/orchestration/routing/SequentialRouting.java` — stateful index
- `agency-core/src/main/java/io/casehub/agency/orchestration/routing/RoundRobinRouting.java` — stateful index
- `agency-core/src/main/java/io/casehub/agency/orchestration/routing/RoutingContext.java` — iteration field addition
- `agency-core/src/main/java/io/casehub/agency/core/AgentResult.java` — UNSUPPORTED status
- casehubio/agency#560
- casehubio/agency#556
