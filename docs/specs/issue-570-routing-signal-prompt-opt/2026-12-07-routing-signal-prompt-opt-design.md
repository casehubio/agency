# Design: Correct routing signal scoring and prompt optimisation lifecycle

**Issue:** casehubio/agency#570
**Branch:** issue-570-routing-signal-prompt-opt
**Date:** 2026-12-07

## Problem

The routing signal providers and prompt optimisation lifecycle have 13 confirmed bugs that fall into four groups: prompt optimisation cannot bootstrap or serve variants correctly, routing signal scores are inflated by duplicate evidence and don't respect exclusions, the triage handler loses structured data, and swarm prompt integration has inconsistent A/B attribution and a resource leak.

## Fix Groups

### Group B — Routing signal correctness (D6, D20, D21, D24)

Independent fixes, no internal dependencies. Work these first to build test confidence.

#### D6: CbrAgentRoutingStrategy — Exclude/Escalate signals ignored

**Bug:** `Exclude` and `Escalate` routing signals are merged as `0.0` score. An excluded candidate can still win if it has a positive experience score.

**Fix:**
1. Before scoring, partition candidates by signal type: filter out any candidate with an `Exclude` signal
2. If any candidate has an `Escalate` signal, return `RoutingResult.escalate()` immediately (escalation takes priority)
3. Add deterministic tie-breaking (alphabetical by worker ID) to replace `HashMap` ordering

**Test:** Candidate with Exclude signal and highest experience score must not appear in result. Escalate signal must produce escalation result.

#### D20: LlmTriageHandler — modifications flattened, maxAttempts unchecked

**Bug:** `parseDecision` calls `asText()` on modification values, flattening structured JSON (objects, arrays) to empty strings. The handler never checks `maxAttempts`, so it can return `Retry` indefinitely.

**Fix:**
1. Change `parseDecision` to preserve modification values as `JsonNode` (the `TriageDecision.Retry` modifications map should carry `JsonNode` values, not `String`)
2. Add a guard: if `context.attemptNumber() >= context.maxAttempts()`, return `Abandon` with a reason regardless of LLM output

**Test:** Structured modification value (nested object) must round-trip intact. Handler at maxAttempts must return Abandon.

#### D21: PredecessorAnalyser — doesn't use predecessor context

**Bug:** Scoring is identical to `PlanCompositionAnalyser`. The predecessor's identity is recorded in the reason string but the score doesn't use it. Evidence is counted 2-3x when multiple providers are active.

**Fix:** Rewrite the scoring loop to differentiate from PlanCompositionAnalyser:
1. For each historical plan trace, find steps matching the target capability and extract their predecessor step (capability + worker at index `i-1`)
2. Group historical outcomes by predecessor pair: `(predecessorCapability, predecessorWorker) → Map<candidateWorker, weightedScore>`
3. If `caseContext` carries predecessor info (e.g. `_routing.predecessor`), filter to that group and score candidates by their success rate in that specific predecessor context
4. If `caseContext` does not carry predecessor info (first step in plan, or engine doesn't populate it), return null (no signal) — do not fall back to plan-composition scoring

**Cross-repo note:** `AgentRoutingContext.caseContext()` is a `JsonNode`. The engine may or may not populate predecessor information. If it doesn't, file an engine issue to add `_routing.predecessor.capabilityName` and `_routing.predecessor.workerName` to the routing context. Until then, the analyser returns null and the signal is inactive — which is correct, since the current implementation is actively wrong (double-counting).

**Test:** Candidate A succeeds globally but fails after predecessor X; candidate B fails globally but succeeds after predecessor X. With predecessor X in caseContext, B must score higher than A. Without predecessor info, analyser must return null.

#### D24: DefaultCbrOutcomeWeights — CANCELLED missing

**Bug:** `CANCELLED` is not in the weights map, so cancelled steps default to `0.0` (same as FAILURE).

**Fix:** Add `CANCELLED` with weight `0.25` (between FAILURE=0.0 and GATE_EXPIRED=0.5). Cancellation is not evidence of incompetence — it means the step was interrupted, not that the worker failed.

**Test:** Cancelled outcome contributes 0.25 weight, not 0.0.

### Group A — Prompt optimisation lifecycle (D4, D5, D23, D12, D13, D11)

Interconnected fixes. Order matters: D4 (bootstrap) → D5 (serving) → D23 (safety) → D12 (thrash) → D13 (delta quality) → D11 (thread safety).

#### D4: PromptOptimisationBatch — first control bootstrap

**Bug:** The only activation path for "control" is guarded by `control != null`. An empty store can never establish a first control.

**Fix:** At the start of `doRun()`, if `store.getActive(signatureId, "control")` returns null:
1. Create a baseline variant with empty delta, no examples, quality score 0.0, no parent
2. Activate it as "control" via `store.activate(signatureId, "control", baseline)`
3. Continue the batch — the next run will create the first experiment against this baseline

**Test:** Starting from an empty store, the batch must create and activate a control variant. A second run must create an experiment against it.

#### D5: A/B serving consistency

**Bug:** `OptimisedFewShotSection` returns null when slot is "experiment" with no active experiment (no fallback). `LlmAgentRoutingStrategy` hard-codes `"control"` for `systemPromptCustomiser`, so instruction deltas from experiments are never served.

**Fix:**
1. `OptimisedFewShotSection`: when the selected slot is "experiment" but no experiment variant is active, fall back to the control variant's examples
2. `LlmAgentRoutingStrategy`: use `selector.selectSlot()` to determine the slot, then pass the selected slot to `systemPromptCustomiser.customise()` — not hard-coded "control"
3. `VariantAwareSystemPromptCustomiser`: read from the slot that `selectSlot()` chose

**Test:** With both control and experiment active, an "experiment" slot must serve the experiment's instruction delta. With only control active, an "experiment" slot must fall back to control examples.

#### D23: SafetyConfig fields unread

**Bug:** `SafetyConfig.enabled`, `maxExperimentCycles`, and `circuitBreakerThreshold` are never read. `VariantSelector.recordOutcome()` has no caller — the circuit breaker is inert.

**Fix:**
1. `PromptOptimisationBatch.doRun()`: check `safetyConfig.enabled()` as a first gate — return `BatchResult.AlreadyRunning` (or a new `Disabled` result) if false
2. Track experiment cycle count per signature; check against `maxExperimentCycles` before creating a new experiment
3. Wire `VariantSelector.recordOutcome()` — call it from the batch after each experiment evaluation, feeding the quality score. The circuit breaker then trips after `circuitBreakerThreshold` consecutive failures.

**Test:** Disabled safety config prevents batch execution. Experiment cycle count exceeding max prevents new experiments. Circuit breaker trips after threshold consecutive failures.

#### D12: Experiment thrash

**Bug:** Quality floor kills an experiment after a single batch below floor. Deterministic optimisers recreate the same variant. Consecutive wins counter is fragile.

**Fix:**
1. Add min-samples gate: don't evaluate quality floor until the experiment has accumulated `minVariantOutcomes` outcomes
2. Record content hash of killed variants (delta text + example IDs). Before activating a new experiment, check if its content hash matches a recently killed variant — if so, skip it (return `NoImprovement`)
3. The min-samples gate uses the existing `OptimiserConfig.minVariantOutcomes` field

**Test:** Experiment with fewer than minVariantOutcomes outcomes must not be killed by quality floor. Re-creating a killed variant (identical content) must return NoImprovement.

#### D13: Empty delta and no inheritance

**Bug:** Whitespace LLM reply becomes an empty-string delta variant. New variants don't inherit parent delta/examples.

**Fix:**
1. After `InstructionOptimiser` strips whitespace, check if result is blank — if so, return the parent's delta (or empty if no parent). Never create a variant with an empty delta that had a non-empty parent.
2. When creating a new variant, copy the parent's examples as a starting point. The optimiser's new examples are merged on top.

**Test:** Whitespace-only LLM response must not produce an empty-delta variant when parent had a delta. New variant must include parent's examples.

#### D11: InMemoryPromptVariantStore thread safety

**Bug:** `ArrayList` and `LinkedHashMap` accessed from both batch and request threads without synchronization.

**Fix:** Replace with concurrent collections:
- `history`: `ConcurrentHashMap<String, List<PromptVariant>>` where each list is wrapped with `Collections.synchronizedList()`
- `activeSlots`: `ConcurrentHashMap<String, ConcurrentHashMap<String, PromptVariant>>`
- Guard `store()` with a per-key lock to prevent lost-update on the history list

**Test:** Concurrent `store()` and `getHistory()` from multiple threads must not throw or lose entries.

### Group C — Swarm prompt integration (C13, C14)

Depends on Group A's D5 fix (consistent A/B serving).

#### C13: Inconsistent A/B slot selection

**Bug:** `SwarmCoordinatorBuilder`, `SwarmOptimisedFewShotSection`, and `SwarmOutcomeRecorder` each independently select A/B slots with different keys. Outcomes are credited to all three signatures regardless of which slot was served.

**Fix:**
1. Select the A/B slot once during `SwarmCoordinatorBuilder.build()`, store it in `SwarmContext`
2. `SwarmOptimisedFewShotSection`: read slot from `SwarmContext`, not independent selection
3. `SwarmOutcomeRecorder`: credit the outcome only to the slot stored in `SwarmContext`

**Test:** Builder, few-shot section, and outcome recorder must all use the same slot value from SwarmContext.

#### C14: SwarmOutcomeRecorder resource leak

**Bug:** The recorder registers with the app-scoped provider in its constructor but `close()` is never called. Each `buildTopology()` leaks a recorder.

**Fix:**
1. Have `SwarmOutcomeRecorder` implement `AutoCloseable`
2. `MultiSwarmTopology` (or whichever component owns the recorder lifecycle) must call `close()` when the swarm terminates
3. Consider making the recorder a field of `SwarmContext` so its lifecycle is tied to the swarm's lifecycle

**Test:** After swarm termination, the recorder must be deregistered from the provider. Creating and closing N swarms must not leak N recorders.

## Ordering

```
D6  ─┐
D20 ─┤ Group B (independent, any order)
D21 ─┤
D24 ─┘
      ↓
D4  → D5 → D23 → D12 → D13 → D11  (Group A, sequential)
                                  ↓
                           C13 → C14  (Group C)
```

## Acceptance Criteria

Per issue #570:
- Starting from an empty variant store, the batch reaches a first promoted control
- The variant whose outcomes are recorded is the variant that was served
- SafetyConfig.enabled, maxExperimentCycles and the circuit breaker take effect
- An Exclude routing signal removes the candidate
- InMemoryPromptVariantStore is safe under concurrent batch and request threads
- Every finding has a regression test that fails before the fix
- Findings marked P are reproduced by a test before any fix
- `mvn --batch-mode install` is green
- Docs updated where behaviour or public API changed

## References

- `agency-core/src/main/java/io/casehub/agency/governance/routing/agent/CbrAgentRoutingStrategy.java` — D6
- `agency-core/src/main/java/io/casehub/agency/governance/routing/agent/PredecessorAnalyser.java` — D21
- `agency-core/src/main/java/io/casehub/agency/governance/routing/agent/DefaultCbrOutcomeWeights.java` — D24
- `agency-core/src/main/java/io/casehub/agency/governance/triage/LlmTriageHandler.java` — D20
- `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatch.java` — D4, D12
- `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/VariantSelector.java` — D23
- `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/SafetyConfig.java` — D23
- `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/runtime/OptimisedFewShotSection.java` — D5
- `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/runtime/InMemoryPromptVariantStore.java` — D11
- `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/optimiser/InstructionOptimiser.java` — D13
- `agency-core/src/main/java/io/casehub/agency/governance/routing/agent/LlmAgentRoutingStrategy.java` — D5
- `agency-core/src/main/java/io/casehub/agency/orchestration/swarm/SwarmCoordinatorBuilder.java` — C13
- `agency-core/src/main/java/io/casehub/agency/orchestration/swarm/prompt/SwarmOptimisedFewShotSection.java` — C13
- `agency-core/src/main/java/io/casehub/agency/orchestration/swarm/prompt/SwarmOutcomeMapper.java` — C13, C14
