## D1: Per-run state via RunContext, strategies stay stateless

**Choice:** A new `RunContext` object is created per `execute()` call. All per-run mutable state moves out of `AbstractExecutionDriver`'s instance fields into `RunContext`. Strategies remain stateless — no change to `ExecutionModel`'s record shape.
**Alternatives:**
- Strategy factories — `ExecutionModel` holds `Supplier<RoutingStrategy>` instead of `RoutingStrategy`. Cleaner encapsulation but changes the model's type signature and breaks all builders and consumers.
- Copy-on-execute — `ExecutionModel.copy()` deep-copies all strategies. Requires strategies to implement `Cloneable` or a copy interface; invasive across the SPI surface.
**Rationale:** RunContext is the least invasive approach. The model record is immutable and widely consumed — changing its type signature ripples across YAML, DSL, annotation front ends and all consumers. Moving mutable state into a per-run context object achieves isolation without touching any public API.
**Trade-offs:** Strategies that genuinely need per-run state (SequentialRouting's index) must read it from RunContext or RoutingContext rather than holding it themselves — a minor indirection.
**Sources:** AbstractExecutionDriver.java:44-71, CancellableBackend.java, SequentialRouting.java:12
**Exploration:** quick
**Status:** captured

## D2: Concurrent dispatch for Parallel and Voting patterns

**Choice:** `dispatchAgents()` dispatches all selected agents concurrently via `Uni.join().all()` when the pattern type is Parallel or Voting. Sequential dispatch remains for Sequence and Supervisor patterns.
**Alternatives:**
- Keep sequential dispatch — simpler, avoids concurrent result collection complexity, but Parallel and Voting patterns don't actually parallelise, defeating their semantic purpose.
**Rationale:** Parallel and Voting patterns exist specifically for concurrent agent execution. Sequential dispatch makes them functionally identical to Sequence, which is misleading.
**Trade-offs:** Concurrent dispatch requires activation checks to be collected before dispatch (they read shared RunContext state). Agent results arrive in non-deterministic order — consumers must not rely on result ordering.
**Sources:** AbstractExecutionDriver.java:209-239 (dispatchAgents), PatternType.java
**Exploration:** quick
**Status:** captured

## D3: ChoreographedDriver blocks on signal() without EventSource

**Choice:** When no `EventSource` is provided, `ChoreographedDriver.runLoop()` calls `eventQueue.take()` (blocking) instead of skipping the wait. The driver is dormant until `signal()` is called externally.
**Alternatives:**
- Make EventSource mandatory — remove the no-arg constructor. Simpler but breaks backward compatibility with existing YAML/DSL usage that constructs choreographed drivers without sources.
- Fall back to OrchestratedDriver — no busy-spin, but loses the ability to `signal()` externally.
**Rationale:** Blocking on the queue preserves the "dormant between iterations" contract without requiring an EventSource, and maintains backward compatibility. The eventQueue moves into RunContext so events from previous runs can't leak.
**Trade-offs:** A choreographed driver without an EventSource and without external `signal()` calls will block forever — this is correct (no event = no work) but callers must be aware.
**Sources:** ChoreographedDriver.java:63-101, EventConcurrencyPolicy.java
**Exploration:** quick
**Status:** captured
