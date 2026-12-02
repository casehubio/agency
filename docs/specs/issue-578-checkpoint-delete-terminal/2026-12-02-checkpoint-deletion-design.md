# Checkpoint Deletion on Terminal Completion

**Issue:** casehubio/agency#578
**Branch:** issue-578-checkpoint-delete-terminal

## Problem

When a pattern execution reaches terminal completion (Complete, Failed, Escalate, Cancelled), the `CheckpointingListener` calls a `DeleteFn` to remove stale checkpoints. The SPI plumbing is in place, but `PatternCheckpointStore.delete()` is a no-op because `EventLogRepository` has no delete API. Stale checkpoints accumulate and cause incorrect resume behaviour if the same case/pattern combination re-runs.

## Design

### Layer 1: SPI (engine-common-core)

Add a default method to `EventLogRepository`:

```java
default void deleteByCaseAndWorkerAndType(
    UUID caseId, String workerId, CaseHubEventType type, String tenancyId) {}
```

Default no-op preserves backward compatibility for any external implementations.

### Layer 2: Implementations (engine)

**InMemoryEventLogRepository** — iterate the store under write lock, remove entries matching caseId + workerId + type + tenancyId.

**JpaEventLogRepository** — bulk `DELETE FROM EventLogEntity e WHERE e.caseId = :caseId AND e.workerId = :workerId AND e.eventType = :type AND e.tenancyId = :tid`. Uses `@Transactional` and `tcm.setTenantContext()` consistent with existing methods.

**SpringJpaEventLogRepository** — identical JPQL, `@Transactional` from Spring.

**TestEventLogRepository** — inherits from `InMemoryEventLogRepository`, no change needed.

### Layer 3: Consumer (agency engine-adapter-core)

Wire `PatternCheckpointStore.delete()` to call `eventLogRepository.deleteByCaseAndWorkerAndType(caseId, patternId, CaseHubEventType.PATTERN_CHECKPOINT, tenancyId)`.

### Layer 4: Tests

**EventLogRepositoryContractTest** — add `deleteByCaseAndWorkerAndType_removesMatchingEntries` to the contract test. Verifies deletion and that non-matching entries survive.

**PatternCheckpointStoreTest** — update `StubEventLogRepository` to implement the delete method. Add test verifying `delete()` removes checkpoints and `findLatest()` returns empty afterward.

**CheckpointingListenerTest** — verify that `DeleteFn` is called with correct arguments on terminal completion (this should already be covered from #565, but verify).

## Scope

No schema migration — event log deletion uses the existing table and indices. No new dependencies. No API changes visible to domain consumers.

## References

- `EventLogRepository.java` — engine-common-core SPI (no delete method today)
- `PatternCheckpointStore.java:61-65` — no-op delete stub
- `CheckpointingListener.java:128-135` — `onTermination` already calls `deleteFn` on non-Continue
- `PatternWorkerFunctionHandler.java:104-107` — passes `checkpointStore::delete` to fresh-run listeners
- casehubio/agency#565 — E9 fix that introduced the `DeleteFn` SPI
