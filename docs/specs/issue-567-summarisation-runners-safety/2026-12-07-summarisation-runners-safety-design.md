# Summarisation Runners — Tenant-Safe, Failure-Safe and Bounded

**Issue:** casehubio/agency#567
**Date:** 2026-12-07
**Scope:** 11 confirmed findings across summarisation-api, cloudevents, summarisation-yaml, and agency-core

## Problem

The summarisation pipeline has a state race for asynchronous summarisers, no per-subscriber isolation on the bus, unbounded partition state, a scheduler with lifecycle hazards, YAML built-ins that cannot be configured through the recorder, and several agency-core consumers that lose tenancy identity or fail open.

## Solution

Fix all 11 findings on a single branch in three phases: foundation fixes in summarisation-api, then YAML surface corrections, then agency-core perception/channel fixes. The runner refactor (collapsing 5 duplicated drain/compact/invoke/handle blocks into one shared path) is the structural spine that hosts the state race, subscriber isolation, and eviction fixes.

---

## Phase 1 — Foundation Fixes (summarisation-api)

### 1.1 EventStreamBus Subscriber Isolation (D15)

`EventStreamBus.publish()` iterates subscribers synchronously. A throwing subscriber prevents delivery to remaining subscribers and propagates the exception into the runner's `thenAccept`, causing a false failure.

**Fix:** Wrap each `callback.accept()` in try-catch. Log the error. Continue to remaining subscribers.

```java
public void publish(LevelEvent<E> event) {
    for (var sub : subscriptions) {
        if (sub.filter().test(event.payload())) {
            try {
                sub.callback().accept(event);
            } catch (RuntimeException e) {
                LOG.log(WARNING, "Subscriber threw during publish", e);
            }
        }
    }
}
```

### 1.2 State Race Fix via Shared Process Path (D3)

Both `SummarisationRunner` and `KeyedSummarisationRunner` read state inside the `synchronized` `tick()` method but write state in a `thenAccept` callback that runs after the monitor is released. Overlapping ticks on an async summariser lose a batch's state.

**Fix:** `.join()` the summariser's `CompletionStage` inside the synchronized block so the entire read→summarise→write→publish sequence runs under the monitor. The returned `CompletionStage<Void>` is always completed.

This matches the virtual-thread model (blocking is free) and how `PipelineTickScheduler` already calls `tick()` (it `.join()`s the result).

**Structural change:** Collapse the 5 duplicated drain→compact→invoke→state-write→publish blocks into a single shared method. Both runners call this shared path, passing their partition/key-specific state resolution as parameters.

The shared method signature:

```java
static <IN, OUT, S> void processAndPublish(
        List<LevelEvent<IN>> batch,
        Compactor<IN> compactor,
        Summariser<IN, OUT> summariser,
        S previousState,
        Consumer<S> stateWriter,
        OutputProcessor<OUT, S> outputProcessor,
        EventStreamBus<OUT> outputBus,
        EventLevel outputLevel,
        String tenancyId,
        long now,
        Consumer<List<LevelEvent<IN>>> onFailure)
```

Each runner resolves its own state (by partition key or typed key), then delegates to this shared method which handles compact→invoke→join→write→publish. The method is package-private static — no new class needed.

### 1.3 State Eviction (D17)

Three sub-problems:

**a) `SummarisationRunner` has no `evictState`:** Add `evictState(String partitionKey)` that removes from `partitionState` and calls `stateStore.delete()`.

**b) `KeyedSummarisationRunner.evictState(K)` doesn't delete from store:** Fix to also call `stateStore.delete(key.toString())`.

**c) `StateStore` has no `delete`:** Add `default void delete(String partitionKey) {}` to `StateStore`. Default no-op preserves backward compatibility. Implementations that support deletion override it.

**d) `KeyedAccumulator` with `staleTimeout=0` grows forever:** This is documented behaviour (groups only drain on completion). No code change — add Javadoc clarifying that `staleTimeout=0` means no stale eviction. Callers that need eviction must use `drainAll()` or `flush()`.

### 1.4 SummarisationRunner.clear() should also clear state

`clear()` only clears the accumulator. Add `partitionState.clear()` to also clear cached state. Same for `KeyedSummarisationRunner.clear()` → `keyState.clear()`.

---

## Phase 2 — CloudEvents + YAML Surface

### 2.1 PipelineTickScheduler Fixes (D16)

**a) Remove local `Tickable`:** Delete the inner `Tickable` interface. Import `io.casehub.agency.summarisation.Tickable` from summarisation-api. The signatures are identical.

**b) `join()` timeout:** Replace `tickable.tick(now).toCompletableFuture().join()` with `.orTimeout(tickTimeoutMs, MILLISECONDS).toCompletableFuture().join()`. Default timeout: 30 seconds. Same for `flush()` in `flushAll()`.

**c) Flush/tick race:** In `stop()`, call `exec.shutdown()` then `exec.awaitTermination()` then `flushAll()`. The `awaitTermination` already waits for the in-progress tick to finish. Only proceed to `flushAll()` after `awaitTermination` returns true. If it returns false (timeout), log a warning and skip flush.

**d) Interval validation:** Reject `intervalMs <= 0` in the constructor with `IllegalArgumentException`.

**e) Start guard after failed start:** If `scheduleAtFixedRate` throws, set `executor = null` so a subsequent `start()` can retry.

### 2.2 Recorder AggregateFields (D9)

The `SummarisationRecorder` hardcodes `List.of()` for `aggregateFields` when creating `PhaseDetectSummariser`. The `LevelDefinition.aggregateFields()` from YAML is never read.

**Fix:** The summariser factory SPI receives only `Map<String, Object> config`. Two options:

**Fix:** Embed `aggregateFields` into the config map before passing to the factory. The recorder reads `LevelDefinition.aggregateFields()` and puts it into the config map under a known key (`"_aggregateFields"`). `PhaseDetectSummariser.create()` reads from that key. This is backward compatible — no factory SPI change required.

### 2.3 Validator Gaps (D18)

Add validation for:

**a) Keyed grouping:** Reject null `keyExpression`. Warn if `staleTimeout` is 0 and `completionExpression` is null (group will never drain).

**b) Phase-detect `count-field` transitions:** Require `threshold` field. Reject unknown `op` values. Reject transitions referencing undeclared states in `from`/`to`.

**c) Null key guard in `PipelineCompiler`:** After evaluating the key expression, check for null result and throw a descriptive error (or skip the event with a warning).

### 2.4 Tiered Delegates (D19)

`SummariserRegistry.createTiered()` creates delegates with `Map.of()` — no config is passed. This means only `pass-through` works as a delegate.

**Fix:** The tiered YAML definition should carry nested config blocks for each delegate tier. `createTiered()` reads the per-tier config from the outer config map and passes it to `create()`. If a tier's type is not specified, it defaults to `pass-through`.

---

## Phase 3 — Agency-Core Perception/Channel

### 3.1 PartitionedObservationService (D10)

**a) `tenancyId = null`:** `publishEvent()` creates `LevelEvent` with null tenancyId. Fix: accept a `Function<E, String> tenancyIdExtractor` in the constructor (nullable). When present, extract tenancyId from the event. When absent, default to null (preserving backward compat via existing constructors).

**b) Remembered partitions freeze:** `drain()` caches the first drain result for non-current partitions in `rememberedCache` and never re-drains. Fix: on each drain, check if the accumulator has new events since the cached result. If so, re-drain and update the cache. Use a generation counter on the accumulator.

**c) Unbounded cache:** Add `evictPartition(String observerId, K partition)` to remove a partition's accumulator and cached result. Callers invoke on partition leave/close.

### 3.2 ObservationPipeline Fail-Closed (D22)

`unwrap()` unconditionally strips `AnnotatedSection` to its inner section, exposing full content when no `PerceptionFilter` processed it.

**Fix:** Track which sections were explicitly passed by a filter stage (e.g., mark them in a `Set<ObservationSection>` during pipeline execution). In `unwrap()`, only unwrap sections that were passed. Drop sections that were not processed — they had capability gates that no filter evaluated.

Implementation: the pipeline's `apply()` method builds a "passed" set. Each filter stage adds sections it returns to this set. After all stages, `unwrap()` checks membership.

### 3.3 ChannelEventAdapter (B8)

**a) `tenancyId = null`:** The `LevelEvent` at line 50 passes null for tenancyId. Fix: extract from `MessageReceivedEvent.tenancyId()` (available on the event) and pass it through.

**b) `occurredAt` NPE:** `event.occurredAt().toEpochMilli()` is outside the try-catch. Fix: move the entire publish line inside the try-catch, or null-check `occurredAt` and fall back to `System.currentTimeMillis()`.

### 3.4 ThreadSummaryObserver (B17)

**a) Rescans whole thread:** `summariseThread()` fetches up to 500 messages and passes `previous` summary to an appending summariser — duplicating content. Fix: either (i) don't pass `previous` when the full message set is rescanned (let the summariser produce a fresh summary from the complete set), or (ii) only fetch messages since the last summary. Option (i) is simpler and correct — a full rescan with no `previous` produces a correct summary.

**b) In-flight trigger dropped:** If a second terminal message arrives while processing the first, it's silently dropped. Fix: use a `compareAndSet` loop — when processing completes, re-check if new terminal messages arrived during processing. If so, re-trigger.

**c) Key stuck in `inFlight`:** If `executor.execute()` throws something other than `RejectedExecutionException`, the key is never removed. Fix: catch all exceptions from `executor.execute()`, not just `RejectedExecutionException`, and remove the key.

---

## Cross-Cutting Concerns

### Testing Strategy

Every finding gets a regression test that fails before the fix:
- D3: Test with an async summariser that completes on a different thread after a delay, assert state is not lost
- D15: Test with a throwing subscriber, assert remaining subscribers still receive the event
- D17: Test that `evictState` removes from both in-memory map and `StateStore`
- D9: Test a phase-detect pipeline with count-field transitions built through the recorder
- D16: Test scheduler stop ordering, timeout, invalid interval
- D18: Test validator rejects null key expression, missing threshold, unknown op
- D19: Test tiered with configured built-in delegates
- D10: Test tenancyId propagation; test remembered partitions update when new events arrive
- D22: Test that annotated sections are dropped when no filter is configured
- B8: Test tenancyId extraction; test null occurredAt doesn't throw
- B17: Test that full rescan doesn't duplicate; test concurrent terminal messages both trigger

### Documentation Updates

- `docs/guides/consumer-guide.md`: document `StateStore.delete()`, `evictState()` on both runners
- `docs/guides/contributor-guide.md`: document the shared process path, fail-closed policy on `ObservationPipeline`
- `CLAUDE.md`: update `StateStore` SPI description to include `delete`

### Backward Compatibility

All changes are backward compatible:
- `StateStore.delete()` has a default no-op implementation
- `PartitionedObservationService` new constructor parameter is nullable with existing constructors preserved
- `EventStreamBus.publish()` behaviour change (try-catch) is a bug fix, not a contract change
- `SummarisationRunner.tick()` returning a completed `CompletionStage` is compatible with callers that compose or join

## References

- casehubio/agency#567 — issue body with all 11 findings
- `summarisation-api/src/main/java/io/casehub/agency/summarisation/SummarisationRunner.java` — D3, D17
- `summarisation-api/src/main/java/io/casehub/agency/summarisation/EventStreamBus.java` — D15
- `summarisation-api/src/main/java/io/casehub/agency/summarisation/KeyedSummarisationRunner.java` — D3, D17
- `summarisation-api/src/main/java/io/casehub/agency/summarisation/KeyedAccumulator.java` — D17
- `summarisation-api/src/main/java/io/casehub/agency/summarisation/StateStore.java` — D17
- `cloudevents/src/main/java/io/casehub/agency/summarisation/cloudevents/PipelineTickScheduler.java` — D16
- `summarisation-yaml/src/main/java/io/casehub/agency/summarisation/yaml/PipelineValidator.java` — D18
- `summarisation-yaml/src/main/java/io/casehub/agency/summarisation/yaml/SummariserRegistry.java` — D19
- `summarisation-yaml-deployment/src/main/java/io/casehub/agency/summarisation/yaml/deployment/SummarisationRecorder.java` — D9 (actual path: `summarisation-yaml/…/runtime/SummarisationRecorder.java`)
- `agency-core/src/main/java/io/casehub/agency/perception/observation/PartitionedObservationService.java` — D10
- `agency-core/src/main/java/io/casehub/agency/perception/observation/affordance/ObservationPipeline.java` — D22
- `agency-core/src/main/java/io/casehub/agency/communication/dispatch/ChannelEventAdapter.java` — B8
- `agency-core/src/main/java/io/casehub/agency/communication/channel/summary/ThreadSummaryObserver.java` — B17
- `agency-core/src/main/java/io/casehub/agency/perception/narrative/DecisionNarrativePipeline.java` — D17
- `docs/specs/issue-254-summarisation-gaps/2026-09-11-summarisation-gaps-design.md` — prior summarisation design
