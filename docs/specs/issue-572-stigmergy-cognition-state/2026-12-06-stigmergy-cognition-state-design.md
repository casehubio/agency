# Correct Stigmergy Observation Dispatch and Per-Agent Cognition State

**Issue:** casehubio/agency#572
**Epic:** casehubio/agency#556 (repository audit)
**Date:** 2026-12-06

## Overview

Five bugs from the 2026-11-29 audit: the observation dispatcher silently drops duplicate pattern ids, the combined summariser template returns no actions, the change-gated emission policy can buffer without bound, one mood mapper is shared across all agents, and the memory hygiene capability area mis-scores agents with no data while using tenant id where agent id is needed.

## C20: ObservationDispatcher duplicate pattern id handling

### Problem

`indexByPatternId()` and `topologicalSort()` both use `Map.put()` with `patternId` as key. When the LLM produces multiple observations with the same pattern id (e.g. two independent detections from different evidence chains), only the last survives. The dispatcher silently drops all but one.

Additionally, `indexByPatternId()` uses `HashMap`, so the iteration order among independent observations is not preserved.

### Fix

Change `indexByPatternId()` to return `Map<String, List<Observation>>`. Change `topologicalSort()` to group observations by pattern id: the topological ordering is by pattern id (dependency edges), but each id maps to a list of `LlmObservation` instances.

In `dispatch()`, iterate the sorted pattern ids, then iterate all observations within each id group, dispatching each to the resolved handler.

### API impact

None — `ObservationHandler.handle()` is called once per observation, same as before. Handlers that assumed uniqueness per batch get more calls, which is correct.

## C21: LlmSummarisers.combined() action parsing

### Problem

`combined()` only parses `LlmObservationResponse` (observations only). It always passes `List.of()` for the `recommendedActions` field of `InterpretationResult`. The method is a stub — it does the same thing as `observation()` but wraps it in `InterpretationResult`.

`InterpretationBuilder.model` and `watchedKeys` are stored but never read by `buildCombined()` or `buildObservation()`.

### Fix

1. Create `LlmCombinedResponse` record with both `List<LlmObservation> observations` and `List<LlmRecommendation> actions` fields.
2. Change `combined()` to invoke with `LlmCombinedResponse.class`, then convert both observations and actions into `InterpretationResult`.
3. Wire `InterpretationBuilder.model` into the `AgentSessionConfig` (the agent provider's model selection).
4. Wire `InterpretationBuilder.watchedKeys` — expose via a getter so consumers can build a `ChangeGatedEmissionPolicy` from it. The builder already has `watchedKeys()` getter (line 76); verify consumers use it.

### API impact

New record: `LlmCombinedResponse`. No breaking changes — `InterpretationResult` already has the `recommendedActions` field, it just gets populated now.

## C22: ChangeGatedEmissionPolicy unbounded buffering

### Problem

`ChangeGatedEmissionPolicy` suppresses emission until a watched key changes. If no watched key ever changes, the `EventAccumulator` in the owning `SummarisationRunner` grows without bound. Since `EmissionPolicy` replaces `WindowPolicy` in the builder API, there's no automatic size cap.

### Fix

Add an optional `maxBufferSize` parameter. When `buffered.size() >= maxBufferSize`, return `true` from `shouldEmit()` regardless of watched key state.

```java
public ChangeGatedEmissionPolicy(Set<String> watchedKeys,
                                 Function<LevelEvent<E>, Set<String>> changedKeyExtractor,
                                 EmissionPolicy<E, ?> delegate,
                                 int maxBufferSize)
```

The existing 3-arg constructor remains for backward compatibility with `maxBufferSize = Integer.MAX_VALUE` (effectively unbounded).

### API impact

New constructor overload. Existing consumers unchanged.

### Verification note (finding marked P)

Write a test that accumulates events without any watched key changes and verifies the buffer grows past a reasonable size. This confirms the unbounded accumulation. Then add `maxBufferSize` and verify emission is forced.

The "empty batch triggers action LLM call" claim from the issue does NOT reproduce — `shouldEmit()` already returns `false` for empty buffers (line 29). Close that sub-claim as not-a-bug.

## C23: CircuitBreakerMoodMapper per-agent isolation

### Problem

`CognitiveEvolutionAdapter` creates one `CircuitBreakerMoodMapper` as a final field. The mapper tracks `previouslyBlocked` as mutable instance state. When `tickIfDue()` is called for agent A (blocked) then agent B (passed), agent B gets a spurious "recovered" mood shift from agent A's blocked state.

### Fix

Replace the single mapper field with:

```java
private final ConcurrentHashMap<String, CircuitBreakerMoodMapper> cbMappers = new ConcurrentHashMap<>();
```

In `tickIfDue()`, retrieve or create per agent:

```java
var mapper = cbMappers.computeIfAbsent(agentId, k -> new CircuitBreakerMoodMapper());
```

### API impact

None — `CircuitBreakerMoodMapper` is package-private, `CognitiveEvolutionAdapter` is the only consumer.

## C24: MemoryHygieneCapabilityArea zero-sample scoring and tenant-keyed mutex

### Problem 1: Zero-sample scoring

`computeQuality()` doesn't check `sampleSize`. When `sampleSize == 0`, the outcome fields are all defaults (0.0 for rates, 0 for counts). This computes: `0.0 * 0.4 + 1.0 * 0.3 + 0.0 * 0.2 + 1.0 * 0.1 = 0.4`, which maps to `BEHIND`. An agent with no data appears unhealthy and triggers unnecessary improvement proposals.

### Fix 1

Add a sample-size guard in `assess()`. When `outcome.sampleSize() < minSampleSize`, return a neutral assessment (healthScore 0.5, AT_PARITY). Use the same `minSampleSize` default (20) as `MemoryHygieneProposalSource`. Accept `minSampleSize` as a constructor parameter.

### Problem 2: Tenant-keyed mutex

`MemoryHygieneProposalSource.propose()` puts `tenancyId` as the value for the `AGENT_KEY` metadata key (line 57). The `MemoryHygieneConflictStrategy` then uses this for mutual exclusion — but it's comparing tenant ids, not agent ids. Only one agent per tenant can run hygiene tuning at a time.

### Fix 2

The `propose()` method receives `tenancyId` from the evolution framework but needs an agent id. Two options:
- Enrich `MemoryHygieneOutcomeProvider` to also supply the agent id — but it's currently a `@FunctionalInterface` taking `tenancyId`
- Add an agent id parameter to `propose()` — but this changes the `ImprovementProposalSource` SPI

The least-invasive fix: make the outcome provider agent-aware. Change its signature from `outcomes(String tenancyId)` to `outcomes(String agentId, String tenancyId)`, and have the proposal source use the agent id for the conflict key. This requires updating `MemoryHygieneCapabilityArea.assess()` to pass the agent id too — it currently receives `tenancyId` as the second parameter but it's actually used as the agent id query key.

Looking at `assess(UUID caseId, String tenancyId)`: the `tenancyId` parameter is passed to `outcomeProvider.outcomes(tenancyId)`. But the test on line 25 passes `"agent-1"` as `tenancyId`. The parameter is overloaded — sometimes it's a tenant, sometimes an agent.

**Simplest correct fix:** Make `MemoryHygieneOutcomeProvider` a two-arg function (agentId, tenancyId). Update `assess()` to accept both. Update `propose()` to use the agent id for the conflict key.

### API impact

`MemoryHygieneOutcomeProvider` signature change (additive — from 1 to 2 string params). `MemoryHygieneCapabilityArea` constructor gains `minSampleSize`. Breaking for direct implementors of `MemoryHygieneOutcomeProvider`, but it's an internal SPI with no known external consumers.

## Testing Strategy

Each finding gets a failing test first (TDD):

| Finding | Test class | Test name pattern |
|---------|-----------|-------------------|
| C20 | `ObservationDispatcherTest` | `dispatch_duplicatePatternIds_bothReachHandler` |
| C21 | `LlmSummarisersTest` | `combined_returnsObservationsAndActions` |
| C22 | `ChangeGatedEmissionPolicyTest` | `shouldEmit_forcesAtMaxBufferSize` |
| C23 | `CognitiveEvolutionAdapterTest` | `moodMapper_isolatedPerAgent` |
| C24a | `MemoryHygieneCapabilityAreaTest` | `assess_neutralWhenInsufficientSamples` |
| C24b | `MemoryHygieneProposalSourceTest` | `propose_usesAgentIdNotTenantIdForConflictKey` |

## Sub-claims closed as not-a-bug

- **C22 "empty observation batches still trigger an action LLM call"** — `shouldEmit()` returns `false` for empty buffers (line 29). The action summariser is never reached with an empty batch. Closed.

## Implementation Order

1. C20 (dispatcher) — independent, no cross-dependencies
2. C21 (combined summariser) — independent
3. C22 (emission policy) — independent, needs P-confirmation test first
4. C23 (mood mapper) — independent
5. C24 (capability area + conflict key) — independent

All five are independent and could be done in any order. Listed by package proximity (stigmergy first, then social).

## References

- `agency-core/.../stigmergy/llm/ObservationDispatcher.java:69-80` — C20 root cause
- `agency-core/.../stigmergy/llm/LlmSummarisers.java:86-133` — C21 stub method
- `agency-core/.../stigmergy/llm/InterpretationBuilder.java:18-19` — C21 unused fields
- `agency-core/.../stigmergy/llm/ChangeGatedEmissionPolicy.java:29` — C22 buffer guard
- `agency-core/.../social/cognition/evolution/CognitiveEvolutionAdapter.java:19` — C23 shared mapper
- `agency-core/.../social/cognition/evolution/CircuitBreakerMoodMapper.java:12` — C23 mutable state
- `agency-core/.../social/memory/evolution/MemoryHygieneCapabilityArea.java:35-44` — C24 scoring
- `agency-core/.../social/memory/evolution/MemoryHygieneProposalSource.java:57` — C24 wrong key
- `agency-core/.../social/memory/evolution/MemoryHygieneConflictStrategy.java:21` — C24 conflict check
- casehubio/agency#556 — parent audit epic
