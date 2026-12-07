# Routing Signal & Prompt Optimisation Fix Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Focal issue:** #570 — Correct routing signal scoring and prompt optimisation lifecycle
**Issue group:** #570

**Goal:** Fix 13 confirmed bugs across routing signal scoring, prompt optimisation lifecycle, triage handler, and swarm prompt integration.

**Architecture:** Four independent fix groups: Group B (routing signals — D6, D20, D21, D24) first because they're independent and build test confidence, then Group A (prompt optimisation lifecycle — D4, D5, D23, D12, D13, D11) in dependency order, then Group C (swarm integration — C13, C14).

**Tech Stack:** Java 17, JUnit 5, Mockito, AssertJ. No CDI container in tests.

## Global Constraints

- All tests are plain JUnit 5 + Mockito — no CDI container
- `mvn --batch-mode install` must be green after each batch
- Every fix requires a regression test that fails before the fix
- Findings marked P must be reproduced by a test before any fix
- `TriageDecision` is in platform-api (provided dependency) — cannot modify its record definitions
- `RoutingSignal`, `CandidateSignal`, `AgentRoutingContext` are in engine-api (provided) — cannot modify
- `RoutingOutcome` is in engine-api — adding `CANCELLED` requires checking if it's already there

---

## Batch 1: Routing signal correctness (D6, D24, D20)

### Task 1: D6 — CbrAgentRoutingStrategy excludes candidates with Exclude signal

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/governance/routing/agent/CbrAgentRoutingStrategy.java:99-119`
- Test: `agency-core/src/test/java/io/casehub/agency/governance/routing/agent/CbrAgentRoutingStrategyTest.java`

**Interfaces:**
- Consumes: `RoutingSignal.CandidateSignal.Exclude`, `RoutingSignal.CandidateSignal.Escalate`, `RoutingSignal.CandidateSignal.Score` from engine-api
- Produces: No new public API — internal fix to `doSelect()`

- [ ] **Step 1: Write failing test — excluded candidate must not win**

```java
@Test
void excludedCandidateIsRemovedFromSelection() {
    // Candidate A has highest experience score but an Exclude signal
    // Candidate B has lower experience score and a Score signal
    var experiences = List.of(
            experienceFor("workerA", RoutingOutcome.SUCCESS, 0.9),
            experienceFor("workerB", RoutingOutcome.SUCCESS, 0.5));
    var context = routingContext(experiences);
    var candidates = List.of(candidateFor("workerA"), candidateFor("workerB"));

    // Signal provider excludes workerA
    when(signalAssembler.assemble(eq(context), any())).thenReturn(Map.of(
            "test-signal", new RoutingSignal(Map.of(
                    "workerA", new RoutingSignal.CandidateSignal.Exclude("policy violation"),
                    "workerB", new RoutingSignal.CandidateSignal.Score(0.1, "ok")))));

    var result = strategy.select(context, candidates);
    assertThat(result.workerId()).isEqualTo("workerB");
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=CbrAgentRoutingStrategyTest#excludedCandidateIsRemovedFromSelection`
Expected: FAIL — workerA wins because Exclude is treated as 0.0 score

- [ ] **Step 3: Write failing test — Escalate signal produces escalation result**

```java
@Test
void escalateSignalReturnsEscalationResult() {
    var context = routingContext(List.of(experienceFor("workerA", RoutingOutcome.SUCCESS, 0.9)));
    var candidates = List.of(candidateFor("workerA"));

    when(signalAssembler.assemble(eq(context), any())).thenReturn(Map.of(
            "test-signal", new RoutingSignal(Map.of(
                    "workerA", new RoutingSignal.CandidateSignal.Escalate(
                            EscalationReason.TRUST_BELOW_THRESHOLD, "trust too low")))));

    var result = strategy.select(context, candidates);
    assertThat(result).isInstanceOf(RoutingResult.Escalated.class);
}
```

- [ ] **Step 4: Write failing test — deterministic tie-breaking**

```java
@Test
void tiesBrokenAlphabeticallyByWorkerId() {
    var experiences = List.of(
            experienceFor("workerB", RoutingOutcome.SUCCESS, 0.5),
            experienceFor("workerA", RoutingOutcome.SUCCESS, 0.5));
    var context = routingContext(experiences);
    var candidates = List.of(candidateFor("workerA"), candidateFor("workerB"));

    var result = strategy.select(context, candidates);
    assertThat(result.workerId()).isEqualTo("workerA");
}
```

- [ ] **Step 5: Implement the fix in `doSelect()`**

In `CbrAgentRoutingStrategy.doSelect()`, after assembling signals (line 100-110), replace the signal merge loop with:

```java
if (signalAssembler != null) {
    final Map<String, RoutingSignal> signals = signalAssembler.assemble(context, eligible);
    for (final var signalEntry : signals.values()) {
        for (final var candidateEntry : signalEntry.candidates().entrySet()) {
            if (!eligibleIds.contains(candidateEntry.getKey())) continue;
            var signal = candidateEntry.getValue();
            if (signal instanceof RoutingSignal.CandidateSignal.Escalate escalate) {
                return RoutingResult.escalate(escalate.reason(), escalate.rationale());
            }
            if (signal instanceof RoutingSignal.CandidateSignal.Exclude) {
                eligibleIds.remove(candidateEntry.getKey());
                finalScores.remove(candidateEntry.getKey());
            } else if (signal instanceof RoutingSignal.CandidateSignal.Score s) {
                finalScores.merge(candidateEntry.getKey(), s.value(), Double::sum);
            }
        }
    }
}
```

Replace the tie-breaking loop (lines 112-119) with:

```java
String bestCandidate = finalScores.entrySet().stream()
        .filter(e -> e.getValue() > 0.0)
        .max(Comparator.<Map.Entry<String, Double>>comparingDouble(Map.Entry::getValue)
                .thenComparing(Map.Entry::getKey))
        .map(Map.Entry::getKey)
        .orElse(null);
```

- [ ] **Step 6: Run all three tests to verify they pass**

Run: `mvn --batch-mode test -pl agency-core -Dtest=CbrAgentRoutingStrategyTest`
Expected: ALL PASS

- [ ] **Step 7: Commit**

```bash
git add agency-core/src/test/java/io/casehub/agency/governance/routing/agent/CbrAgentRoutingStrategyTest.java agency-core/src/main/java/io/casehub/agency/governance/routing/agent/CbrAgentRoutingStrategy.java
git commit -m "fix(#570): D6 — exclude/escalate signals respected in CBR routing

Exclude signals now remove candidates from the pool instead of scoring
them as 0.0. Escalate signals return an escalation result immediately.
Ties are broken alphabetically by worker ID for determinism.

Refs casehubio/agency#570"
```

### Task 2: D24 — Add CANCELLED to DefaultCbrOutcomeWeights

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/governance/routing/agent/DefaultCbrOutcomeWeights.java:23-28`
- Test: `agency-core/src/test/java/io/casehub/agency/governance/routing/agent/DefaultCbrOutcomeWeightsTest.java` (may need creation)

**Interfaces:**
- Consumes: `RoutingOutcome` enum from engine-api
- Produces: No new public API

- [ ] **Step 1: Check if RoutingOutcome.CANCELLED exists in engine-api**

```bash
# Search engine-api for CANCELLED in RoutingOutcome
```

Use `ide_search_text` for `CANCELLED` in `RoutingOutcome.java`.

- [ ] **Step 2: Write failing test — CANCELLED weight is 0.25**

```java
@Test
void cancelledOutcomeHasDistinctWeight() {
    var weights = new DefaultCbrOutcomeWeights().weights();
    // If CANCELLED exists in RoutingOutcome:
    assertThat(weights.get(RoutingOutcome.CANCELLED)).isEqualTo(0.25);
    // If not, this task becomes: file engine issue for CANCELLED, skip weight addition
}
```

- [ ] **Step 3: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=DefaultCbrOutcomeWeightsTest#cancelledOutcomeHasDistinctWeight`
Expected: FAIL — CANCELLED not in map (NPE on get, or no such enum constant)

- [ ] **Step 4: Add CANCELLED to the map**

In `DefaultCbrOutcomeWeights`, change `Map.of()` (4 entries) to `Map.of()` (5 entries):

```java
private static final Map<RoutingOutcome, Double> DEFAULTS =
    Map.of(
        RoutingOutcome.SUCCESS, 1.0,
        RoutingOutcome.GATE_EXPIRED, 0.5,
        RoutingOutcome.GATE_REJECTED, 0.25,
        RoutingOutcome.CANCELLED, 0.25,
        RoutingOutcome.FAILURE, 0.0);
```

If `RoutingOutcome.CANCELLED` does not exist in engine-api, skip this task and file an engine issue. Document the gap in the commit.

- [ ] **Step 5: Run test to verify it passes**

Run: `mvn --batch-mode test -pl agency-core -Dtest=DefaultCbrOutcomeWeightsTest`
Expected: PASS

- [ ] **Step 6: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/governance/routing/agent/DefaultCbrOutcomeWeights.java agency-core/src/test/java/io/casehub/agency/governance/routing/agent/DefaultCbrOutcomeWeightsTest.java
git commit -m "fix(#570): D24 — add CANCELLED weight to CBR outcome weights

CANCELLED outcomes now score 0.25 instead of defaulting to 0.0 (same as
FAILURE). Cancellation is not evidence of worker incompetence.

Refs casehubio/agency#570"
```

### Task 3: D20 — LlmTriageHandler preserves structured modifications

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/governance/triage/LlmTriageHandler.java:59-66,107-122`
- Test: `agency-core/src/test/java/io/casehub/agency/governance/triage/LlmTriageHandlerTest.java`

**Interfaces:**
- Consumes: `TriageContext` from platform-api (`attemptNumber()`, `maxAttempts()`)
- Produces: `TriageDecision.Retry(Map<String, Object>)` — modifications values are now proper Java objects, not flattened strings

- [ ] **Step 1: Write failing test — structured modification preserved**

```java
@Test
void structuredModificationsPreserved() {
    // LLM returns: {"decision":"retry","reason":"adjust","modifications":{"config":{"timeout":30,"retries":3}}}
    var responseNode = objectMapper.createObjectNode();
    responseNode.put("decision", "retry");
    responseNode.put("reason", "adjust config");
    var modsNode = responseNode.putObject("modifications");
    var configNode = modsNode.putObject("config");
    configNode.put("timeout", 30);
    configNode.put("retries", 3);

    mockAgentResponse(responseNode);

    var decision = handler.evaluate(triageContext(1, 5));
    assertThat(decision).isInstanceOf(TriageDecision.Retry.class);
    var retry = (TriageDecision.Retry) decision;
    // The "config" value should not be an empty string
    assertThat(retry.modifications().get("config")).isNotNull();
    assertThat(retry.modifications().get("config").toString()).contains("timeout");
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=LlmTriageHandlerTest#structuredModificationsPreserved`
Expected: FAIL — config value is "" (asText() on an ObjectNode)

- [ ] **Step 3: Write failing test — maxAttempts enforcement**

```java
@Test
void returnsAbandonWhenAtMaxAttempts() {
    var responseNode = objectMapper.createObjectNode();
    responseNode.put("decision", "retry");
    responseNode.put("reason", "try again");

    mockAgentResponse(responseNode);

    var decision = handler.evaluate(triageContext(5, 5));
    assertThat(decision).isInstanceOf(TriageDecision.Abandon.class);
}
```

- [ ] **Step 4: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=LlmTriageHandlerTest#returnsAbandonWhenAtMaxAttempts`
Expected: FAIL — returns Retry instead of Abandon

- [ ] **Step 5: Implement the fix**

In `LlmTriageHandler.evaluate()`, add maxAttempts guard before LLM invocation:

```java
@Override
public TriageDecision evaluate(TriageContext context) {
    if (context.attemptNumber() >= context.maxAttempts()) {
        return new TriageDecision.Abandon(
                "max attempts reached (" + context.maxAttempts() + ")");
    }
    // ... existing LLM invocation
}
```

In `parseDecision()`, replace `entry.getValue().asText()` with a type-preserving conversion:

```java
modsNode.fields().forEachRemaining(entry ->
        modifications.put(entry.getKey(), toJavaValue(entry.getValue())));
```

Add a private helper:

```java
private static Object toJavaValue(JsonNode node) {
    if (node.isTextual()) return node.asText();
    if (node.isNumber()) return node.numberValue();
    if (node.isBoolean()) return node.asBoolean();
    if (node.isNull()) return null;
    return node; // preserve objects and arrays as JsonNode
}
```

- [ ] **Step 6: Run all triage tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=LlmTriageHandlerTest`
Expected: ALL PASS

- [ ] **Step 7: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/governance/triage/LlmTriageHandler.java agency-core/src/test/java/io/casehub/agency/governance/triage/LlmTriageHandlerTest.java
git commit -m "fix(#570): D20 — preserve structured triage modifications, enforce maxAttempts

Modification values now preserve their original type (objects, arrays,
numbers) instead of being flattened via asText(). Handler returns Abandon
when attemptNumber >= maxAttempts regardless of LLM output.

Refs casehubio/agency#570"
```

## Batch 2: Routing signal correctness (D21) + Full build check

### Task 4: D21 — PredecessorAnalyser uses actual predecessor context

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/governance/routing/agent/PredecessorAnalyser.java:32-96`
- Test: `agency-core/src/test/java/io/casehub/agency/governance/routing/agent/PredecessorAnalyserTest.java`

**Interfaces:**
- Consumes: `AgentRoutingContext.caseContext()` (JsonNode) — reads `_routing.predecessor.capabilityName` and `_routing.predecessor.workerName`
- Produces: `RoutingSignal` (unchanged) or `null` (when no predecessor info available)

- [ ] **Step 1: Write failing test — returns null when no predecessor in caseContext**

```java
@Test
void returnsNullWhenNoPredecessorInContext() {
    var context = routingContextWithPredecessor(null, null);
    var eligible = List.of(candidateFor("workerA"));

    var signal = analyser.evaluate(context, eligible);
    assertThat(signal).isNull();
}
```

- [ ] **Step 2: Write failing test — scores by predecessor-specific performance**

```java
@Test
void scoresByPredecessorSpecificPerformance() {
    // workerA succeeds globally but fails after predecessor "capX:workerX"
    // workerB fails globally but succeeds after predecessor "capX:workerX"
    var experiences = List.of(
            experienceWithPredecessor("capX", "workerX", "workerA", RoutingOutcome.FAILURE, 0.9),
            experienceWithPredecessor("capX", "workerX", "workerB", RoutingOutcome.SUCCESS, 0.9),
            experienceWithPredecessor("capY", "workerY", "workerA", RoutingOutcome.SUCCESS, 0.9),
            experienceWithPredecessor("capY", "workerY", "workerB", RoutingOutcome.FAILURE, 0.9));

    var context = routingContextWithPredecessor("capX", "workerX", experiences);
    var eligible = List.of(candidateFor("workerA"), candidateFor("workerB"));

    var signal = analyser.evaluate(context, eligible);
    assertThat(signal).isNotNull();
    var scoreA = ((RoutingSignal.CandidateSignal.Score) signal.candidates().get("workerA")).value();
    var scoreB = ((RoutingSignal.CandidateSignal.Score) signal.candidates().get("workerB")).value();
    assertThat(scoreB).isGreaterThan(scoreA);
}
```

- [ ] **Step 3: Run tests to verify they fail**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PredecessorAnalyserTest`
Expected: FAIL — current implementation ignores predecessor context

- [ ] **Step 4: Rewrite `evaluate()` to use predecessor context**

```java
@Override
public @Nullable RoutingSignal evaluate(AgentRoutingContext context, List<AgentCandidate> eligible) {
    var predecessorNode = context.caseContext() != null
            ? context.caseContext().path("_routing").path("predecessor") : null;
    if (predecessorNode == null || predecessorNode.isMissingNode()
            || !predecessorNode.has("capabilityName") || !predecessorNode.has("workerName")) {
        return null;
    }

    String predCapability = predecessorNode.get("capabilityName").asText();
    String predWorker = predecessorNode.get("workerName").asText();

    List<RetrievedExperience> experiences = context.experiences();
    if (experiences == null || experiences.isEmpty()) return null;

    Set<String> eligibleIds = eligible.stream()
            .map(AgentCandidate::workerId).collect(Collectors.toSet());
    Map<String, Double> weights = caseOutcomeWeights.weights();
    Map<String, double[]> workerStats = new HashMap<>();

    for (var exp : experiences) {
        if (exp.planTrace().size() < 2) continue;
        double relevance = Math.max(0.0, exp.similarityScore());
        if (relevance == 0.0) continue;
        double caseWeight = CaseOutcomes.weightOf(weights, exp.outcome());
        if (caseWeight == 0.0) continue;

        List<ExperiencePlanStep> sorted = exp.planTrace().stream()
                .sorted(Comparator.comparingInt(ExperiencePlanStep::priority))
                .toList();

        for (int i = 1; i < sorted.size(); i++) {
            ExperiencePlanStep step = sorted.get(i);
            if (!context.capabilityName().equals(step.capabilityName())
                    || step.workerName() == null
                    || !eligibleIds.contains(step.workerName())) {
                continue;
            }
            ExperiencePlanStep predecessor = sorted.get(i - 1);
            if (!predCapability.equals(predecessor.capabilityName())
                    || !predWorker.equals(predecessor.workerName())) {
                continue;
            }
            var stats = workerStats.computeIfAbsent(step.workerName(), k -> new double[]{0.0, 0.0});
            stats[0] += caseWeight * relevance;
            stats[1] += relevance;
        }
    }

    if (workerStats.isEmpty()) return null;

    Map<String, RoutingSignal.CandidateSignal> candidates = new HashMap<>();
    for (var entry : workerStats.entrySet()) {
        double evidenceMass = entry.getValue()[1];
        if (evidenceMass > 0.0) {
            double score = entry.getValue()[0] / evidenceMass;
            candidates.put(entry.getKey(),
                    new RoutingSignal.CandidateSignal.Score(score,
                            "predecessor analysis (after " + predCapability + ":" + predWorker + ")"));
        }
    }

    return candidates.isEmpty() ? null : new RoutingSignal(candidates);
}
```

- [ ] **Step 5: Run all predecessor analyser tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PredecessorAnalyserTest`
Expected: ALL PASS

- [ ] **Step 6: Run full build to verify batch integrity**

Run: `mvn --batch-mode install`
Expected: BUILD SUCCESS

- [ ] **Step 7: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/governance/routing/agent/PredecessorAnalyser.java agency-core/src/test/java/io/casehub/agency/governance/routing/agent/PredecessorAnalyserTest.java
git commit -m "fix(#570): D21 — PredecessorAnalyser uses actual predecessor context

Rewritten to filter historical plan traces by the current case's actual
predecessor (capability + worker from caseContext). Returns null when no
predecessor info is available, preventing evidence double-counting with
PlanCompositionAnalyser.

Refs casehubio/agency#570"
```

## Batch 3: Prompt optimisation lifecycle bootstrap (D4, D5)

### Task 5: D4 — PromptOptimisationBatch bootstraps first control

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatch.java:59-73`
- Test: `agency-core/src/test/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatchTest.java`

**Interfaces:**
- Consumes: `PromptVariantStore.getActive()`, `PromptVariantStore.store()`, `PromptVariantStore.activate()`
- Produces: Baseline control variant with empty delta, no examples, quality 0.0

- [ ] **Step 1: Write failing test — bootstrap from empty store**

```java
@Test
void bootstrapsBaselineControlFromEmptyStore() {
    when(store.getActive(SIGNATURE_ID, "control")).thenReturn(null);
    when(store.getActive(SIGNATURE_ID, "experiment")).thenReturn(null);

    var result = batch.run(signature, sufficientDataset(), config).toCompletableFuture().join();

    // Should create and activate a baseline control
    verify(store).store(argThat(v ->
            v.signatureId().equals(SIGNATURE_ID)
            && v.instructionDelta().isEmpty()
            && v.examples().isEmpty()));
    verify(store).activate(eq(SIGNATURE_ID), any(), eq("control"));
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PromptOptimisationBatchTest#bootstrapsBaselineControlFromEmptyStore`
Expected: FAIL — no store/activate calls for control when control is null

- [ ] **Step 3: Write failing test — second run creates experiment against baseline**

```java
@Test
void secondRunCreatesExperimentAgainstBaseline() {
    var baseline = baselineControl();
    when(store.getActive(SIGNATURE_ID, "control")).thenReturn(baseline);
    when(store.getActive(SIGNATURE_ID, "experiment")).thenReturn(null);
    mockOptimiserResult();

    var result = batch.run(signature, sufficientDataset(), config).toCompletableFuture().join();

    assertThat(result).isInstanceOf(BatchResult.VariantCreated.class);
    verify(store).activate(eq(SIGNATURE_ID), any(), eq("experiment"));
}
```

- [ ] **Step 4: Implement bootstrap logic**

At the start of `doRun()`, after checking outcome count (line 73), add:

```java
var control = store.getActive(signature.id(), "control");
if (control == null) {
    var baselineId = UUID.randomUUID().toString();
    var baseline = new PromptVariant(signature.id(), baselineId,
            List.of(), "", 0.0, Instant.now(), null, 0);
    store.store(baseline);
    store.activate(signature.id(), baselineId, "control");
    return CompletableFuture.completedFuture(
            new BatchResult.VariantCreated(baseline, "control"));
}
```

- [ ] **Step 5: Run all batch tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PromptOptimisationBatchTest`
Expected: ALL PASS

- [ ] **Step 6: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatch.java agency-core/src/test/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatchTest.java
git commit -m "fix(#570): D4 — bootstrap baseline control from empty variant store

When the store has no control variant, the batch creates a baseline with
empty delta and no examples, activates it as control, and returns. The
next batch run creates the first experiment against this baseline.

Refs casehubio/agency#570"
```

### Task 6: D5 — Consistent A/B variant serving

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/runtime/OptimisedFewShotSection.java:26-31`
- Modify: `agency-core/src/main/java/io/casehub/agency/governance/routing/agent/LlmAgentRoutingStrategy.java:118` (systemPromptCustomiser slot)
- Test: `agency-core/src/test/java/io/casehub/agency/optimisation/prompt/runtime/OptimisedFewShotSectionTest.java` (create if needed)
- Test: `agency-core/src/test/java/io/casehub/agency/governance/routing/agent/LlmAgentRoutingStrategyTest.java`

**Interfaces:**
- Consumes: `VariantSelector.selectSlot()`, `PromptVariantStore.getActive()`
- Produces: Consistent variant serving — experiment slot serves experiment examples; falls back to control when no experiment exists

- [ ] **Step 1: Write failing test — experiment slot falls back to control examples**

```java
@Test
void experimentSlotFallsBackToControlExamples() {
    when(selector.selectSlot(any(), any())).thenReturn("experiment");
    when(store.getActive(SIGNATURE_ID, "experiment")).thenReturn(null);
    when(store.getActive(SIGNATURE_ID, "control")).thenReturn(controlWithExamples());

    var result = section.render(context, eligible);
    assertThat(result).isNotNull();
    assertThat(result).contains("Successful routing examples");
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=OptimisedFewShotSectionTest#experimentSlotFallsBackToControlExamples`
Expected: FAIL — returns null when experiment slot has no active variant

- [ ] **Step 3: Fix OptimisedFewShotSection.render()**

```java
@Override
public @Nullable String render(AgentRoutingContext context, List<AgentCandidate> eligible) {
    var slot = selector.selectSlot(context.caseId(), context.capabilityName());
    var variant = store.getActive(signatureId, slot);
    if (variant == null && "experiment".equals(slot)) {
        variant = store.getActive(signatureId, "control");
    }
    if (variant == null || variant.examples().isEmpty()) return null;
    return formatExamples(variant.examples());
}
```

- [ ] **Step 4: Write failing test — LlmAgentRoutingStrategy uses selected slot for customiser**

```java
@Test
void usesSelectedSlotForSystemPromptCustomiser() {
    when(selector.selectSlot(any(), any())).thenReturn("experiment");
    // Verify customiser is called with "experiment" slot, not hard-coded "control"
    // (Exact assertion depends on how the customiser is invoked)
}
```

- [ ] **Step 5: Fix LlmAgentRoutingStrategy — use `selectSlot()` instead of hard-coded "control"**

Find the line in `LlmAgentRoutingStrategy` that hard-codes `"control"` and replace with `selector.selectSlot(context.caseId(), context.capabilityName())`. The selector must be injected via constructor.

- [ ] **Step 6: Run all affected tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=OptimisedFewShotSectionTest,LlmAgentRoutingStrategyTest`
Expected: ALL PASS

- [ ] **Step 7: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/optimisation/prompt/runtime/OptimisedFewShotSection.java agency-core/src/main/java/io/casehub/agency/governance/routing/agent/LlmAgentRoutingStrategy.java agency-core/src/test/java/io/casehub/agency/optimisation/prompt/runtime/OptimisedFewShotSectionTest.java agency-core/src/test/java/io/casehub/agency/governance/routing/agent/LlmAgentRoutingStrategyTest.java
git commit -m "fix(#570): D5 — consistent A/B variant serving

OptimisedFewShotSection now falls back to control examples when experiment
slot has no active variant. LlmAgentRoutingStrategy uses the selected
slot for prompt customisation instead of hard-coding 'control'.

Refs casehubio/agency#570"
```

## Batch 4: Prompt optimisation safety and stability (D23, D12, D13)

### Task 7: D23 — Wire SafetyConfig fields into batch

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatch.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/VariantSelector.java` (wire `recordOutcome()`)
- Test: `agency-core/src/test/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatchTest.java`
- Test: `agency-core/src/test/java/io/casehub/agency/optimisation/prompt/VariantSelectorTest.java`

**Interfaces:**
- Consumes: `SafetyConfig.enabled()`, `SafetyConfig.maxExperimentCycles()`, `SafetyConfig.circuitBreakerThreshold()`
- Produces: New `BatchResult.Disabled` variant (or reuse `AlreadyRunning`), experiment cycle enforcement

- [ ] **Step 1: Write failing test — disabled safety config prevents batch**

```java
@Test
void disabledSafetyConfigPreventsBatchExecution() {
    var disabledConfig = new SafetyConfig(0.3, 5, Duration.ofDays(30), 5, false);
    var batch = new PromptOptimisationBatch(optimisers, metric, store, disabledConfig);

    var result = batch.run(signature, sufficientDataset(), config).toCompletableFuture().join();
    assertThat(result).isInstanceOf(BatchResult.AlreadyRunning.class);
}
```

- [ ] **Step 2: Write failing test — experiment cycle limit enforced**

```java
@Test
void experimentCycleLimitPreventsNewExperiment() {
    // Set up: control active, no experiment, but maxExperimentCycles already reached
    when(store.getActive(SIGNATURE_ID, "control")).thenReturn(controlVariant());
    when(store.getActive(SIGNATURE_ID, "experiment")).thenReturn(null);
    when(store.getHistory(eq(SIGNATURE_ID), anyInt())).thenReturn(
            nVariants(6)); // more than maxExperimentCycles=5

    var result = batch.run(signature, sufficientDataset(), config).toCompletableFuture().join();
    assertThat(result).isInstanceOf(BatchResult.NoImprovement.class);
}
```

- [ ] **Step 3: Write failing test — circuit breaker records outcomes**

```java
@Test
void circuitBreakerRecordsOutcomeFromBatch() {
    // After batch evaluates an experiment, VariantSelector.recordOutcome() should be called
    when(store.getActive(SIGNATURE_ID, "control")).thenReturn(controlVariant());
    when(store.getActive(SIGNATURE_ID, "experiment")).thenReturn(experimentVariant());

    batch.run(signature, datasetWithExperimentOutcomes(), config).toCompletableFuture().join();

    verify(selector).recordOutcome(eq(SIGNATURE_ID), anyBoolean());
}
```

- [ ] **Step 4: Implement safety gates**

In `doRun()`, add at the top:

```java
if (!safetyConfig.enabled()) {
    return CompletableFuture.completedFuture(
            new BatchResult.AlreadyRunning(signature.id()));
}
```

Before creating a new experiment (line 138-147), add cycle count check:

```java
long experimentCount = store.getHistory(signature.id(), Integer.MAX_VALUE).stream()
        .filter(v -> v.parentVariantId() != null)
        .count();
if (experimentCount >= safetyConfig.maxExperimentCycles()) {
    return CompletableFuture.completedFuture(
            new BatchResult.NoImprovement(controlScore, 0.0));
}
```

After evaluating experiment quality, wire `selector.recordOutcome()`:

```java
if (selector != null) {
    selector.recordOutcome(signature.id(),
            experimentScore >= safetyConfig.qualityFloor());
}
```

The `VariantSelector` needs to be passed to `PromptOptimisationBatch` — add it as a constructor parameter (nullable, for backward compatibility).

- [ ] **Step 5: Run all batch and selector tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PromptOptimisationBatchTest,VariantSelectorTest`
Expected: ALL PASS

- [ ] **Step 6: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatch.java agency-core/src/main/java/io/casehub/agency/optimisation/prompt/VariantSelector.java agency-core/src/test/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatchTest.java agency-core/src/test/java/io/casehub/agency/optimisation/prompt/VariantSelectorTest.java
git commit -m "fix(#570): D23 — wire SafetyConfig.enabled, maxExperimentCycles, circuit breaker

Batch checks enabled() as first gate. Experiment cycle count enforced
against maxExperimentCycles. VariantSelector.recordOutcome() wired after
experiment evaluation to activate circuit breaker.

Refs casehubio/agency#570"
```

### Task 8: D12 — Min-samples gate and content-hash cooldown for experiment thrash

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatch.java:80-88`
- Test: `agency-core/src/test/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatchTest.java`

**Interfaces:**
- Consumes: `OptimiserConfig.minVariantOutcomes()`, `PromptVariant.instructionDelta()`, `PromptVariant.examples()`
- Produces: Min-samples gating on floor check; killed variant content hash tracking

- [ ] **Step 1: Write failing test — experiment below floor survives when under min-samples**

```java
@Test
void experimentBelowFloorSurvivesWhenUnderMinSamples() {
    var experiment = experimentWithScore(0.1); // below floor=0.3
    when(store.getActive(SIGNATURE_ID, "control")).thenReturn(controlVariant());
    when(store.getActive(SIGNATURE_ID, "experiment")).thenReturn(experiment);

    // Dataset has experiment outcomes, but fewer than minVariantOutcomes
    var dataset = datasetWithExperimentOutcomes(experiment.variantId(), 3); // min is 20

    batch.run(signature, dataset, config).toCompletableFuture().join();

    // Experiment should NOT be deactivated
    verify(store, never()).activate(eq(SIGNATURE_ID), isNull(), eq("experiment"));
}
```

- [ ] **Step 2: Write failing test — killed variant content hash blocks re-creation**

```java
@Test
void killedVariantContentHashBlocksReCreation() {
    // First run: experiment killed by quality floor
    var experiment = experimentWithScore(0.1);
    when(store.getActive(SIGNATURE_ID, "control")).thenReturn(controlVariant());
    when(store.getActive(SIGNATURE_ID, "experiment"))
            .thenReturn(experiment)
            .thenReturn(null);

    var dataset = datasetWithExperimentOutcomes(experiment.variantId(), 25);
    batch.run(signature, dataset, config).toCompletableFuture().join();

    // Second run: optimiser produces identical content
    mockOptimiserResultWithContent(experiment.instructionDelta(), experiment.examples());

    var result = batch.run(signature, dataset, config).toCompletableFuture().join();
    assertThat(result).isInstanceOf(BatchResult.NoImprovement.class);
}
```

- [ ] **Step 3: Run tests to verify they fail**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PromptOptimisationBatchTest`
Expected: FAIL

- [ ] **Step 4: Implement min-samples gate and cooldown**

Add a field to `PromptOptimisationBatch`:

```java
private final Set<String> killedContentHashes = ConcurrentHashMap.newKeySet();
```

In the floor check (line 80-88), add min-samples gate:

```java
if (currentExperiment != null) {
    var expOutcomes = byVariant.getOrDefault(currentExperiment.variantId(), List.of());
    if (expOutcomes.size() >= config.minVariantOutcomes()
            && experimentScore < safetyConfig.qualityFloor()) {
        killedContentHashes.add(contentHash(currentExperiment));
        store.activate(signature.id(), null, "experiment");
        currentExperiment = null;
    }
}
```

In the new variant creation path, check content hash:

```java
.thenApply(newVariant -> {
    if (newVariant == null || killedContentHashes.contains(contentHash(newVariant))) {
        return (BatchResult) new BatchResult.NoImprovement(controlScore, 0.0);
    }
    // ... existing store + activate
});
```

Add content hash helper:

```java
private static String contentHash(PromptVariant variant) {
    return Integer.toHexString(Objects.hash(
            variant.instructionDelta(),
            variant.examples().stream().map(FewShotExample::input).toList()));
}
```

- [ ] **Step 5: Run all batch tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PromptOptimisationBatchTest`
Expected: ALL PASS

- [ ] **Step 6: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatch.java agency-core/src/test/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatchTest.java
git commit -m "fix(#570): D12 — min-samples gate and content-hash cooldown for thrash prevention

Quality floor check now requires minVariantOutcomes before killing an
experiment. Killed variant content hashes are tracked to prevent
deterministic optimisers from re-creating identical variants.

Refs casehubio/agency#570"
```

### Task 9: D13 — Prevent empty-delta variants, inherit parent content

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/optimiser/InstructionOptimiser.java:45-67`
- Modify: `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatch.java:161-215` (variant creation)
- Test: `agency-core/src/test/java/io/casehub/agency/optimisation/prompt/optimiser/InstructionOptimiserTest.java`
- Test: `agency-core/src/test/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatchTest.java`

**Interfaces:**
- Consumes: `OptimiserResult.instructionDelta()`, `PromptVariant.examples()`, `PromptVariant.instructionDelta()`
- Produces: Variants that always have non-blank delta when parent had delta; new variants inherit parent examples

- [ ] **Step 1: Write failing test — blank LLM response preserves parent delta**

```java
@Test
void blankLlmResponsePreservesParentDelta() {
    var parent = variantWithDelta("Be concise and precise");
    mockLlmResponse("   "); // whitespace-only response

    var result = optimiser.optimise(signature, parent, dataset, config)
            .toCompletableFuture().join();

    assertThat(result.instructionDelta()).isEqualTo("Be concise and precise");
}
```

- [ ] **Step 2: Write failing test — new variant inherits parent examples**

```java
@Test
void newVariantInheritsParentExamples() {
    var parentExamples = List.of(fewShotExample("input1", "output1"));
    var parent = variantWithExamples(parentExamples);
    mockOptimiserResultWithExamples(List.of(fewShotExample("input2", "output2")));

    when(store.getActive(SIGNATURE_ID, "control")).thenReturn(parent);
    when(store.getActive(SIGNATURE_ID, "experiment")).thenReturn(null);

    batch.run(signature, sufficientDataset(), config).toCompletableFuture().join();

    verify(store).store(argThat(v ->
            v.examples().size() >= 1)); // at minimum has parent examples
}
```

- [ ] **Step 3: Run tests to verify they fail**

Expected: FAIL — blank response produces empty delta; new variant has only optimiser examples

- [ ] **Step 4: Fix InstructionOptimiser — preserve parent delta on blank response**

In `InstructionOptimiser.optimise()`, after stripping the LLM response:

```java
var stripped = s.value().strip();
var delta = stripped.isBlank()
        ? (currentVariant != null ? currentVariant.instructionDelta() : "")
        : stripped;
```

- [ ] **Step 5: Fix PromptOptimisationBatch — inherit parent examples in new variants**

In `runOptimisersAndCreateVariant()`, when constructing the new `PromptVariant`, merge parent examples with optimiser examples:

```java
var mergedExamples = new ArrayList<>(parent != null ? parent.examples() : List.of());
for (var newExample : optimiserResult.examples()) {
    if (mergedExamples.stream().noneMatch(e -> e.input().equals(newExample.input()))) {
        mergedExamples.add(newExample);
    }
}
```

- [ ] **Step 6: Run all affected tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=InstructionOptimiserTest,PromptOptimisationBatchTest`
Expected: ALL PASS

- [ ] **Step 7: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/optimisation/prompt/optimiser/InstructionOptimiser.java agency-core/src/main/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatch.java agency-core/src/test/java/io/casehub/agency/optimisation/prompt/optimiser/InstructionOptimiserTest.java agency-core/src/test/java/io/casehub/agency/optimisation/prompt/PromptOptimisationBatchTest.java
git commit -m "fix(#570): D13 — prevent empty-delta variants, inherit parent content

Blank LLM response now preserves parent's instruction delta instead of
creating an empty-delta variant. New variants inherit parent's few-shot
examples, deduplicating by input.

Refs casehubio/agency#570"
```

## Batch 5: Thread safety and swarm integration (D11, C13, C14)

### Task 10: D11 — InMemoryPromptVariantStore thread safety

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/optimisation/prompt/runtime/InMemoryPromptVariantStore.java`
- Test: `agency-core/src/test/java/io/casehub/agency/optimisation/prompt/runtime/InMemoryPromptVariantStoreTest.java` (create)

**Interfaces:**
- Consumes: `PromptVariantStore` SPI (unchanged)
- Produces: Thread-safe implementation

- [ ] **Step 1: Write failing test — concurrent store and getHistory**

```java
@Test
void concurrentStoreAndGetHistoryDoNotThrow() throws Exception {
    var store = new InMemoryPromptVariantStore();
    var baseline = new PromptVariant("sig1", "v0", List.of(), "", 0.0,
            Instant.now(), null, 0);
    store.store(baseline);
    store.activate("sig1", "v0", "control");

    var executor = Executors.newFixedThreadPool(8);
    var latch = new CountDownLatch(1);
    var futures = new ArrayList<Future<?>>();

    for (int i = 0; i < 100; i++) {
        final int idx = i;
        futures.add(executor.submit(() -> {
            latch.await();
            var variant = new PromptVariant("sig1", "v" + idx, List.of(), "",
                    0.0, Instant.now(), null, 0);
            store.store(variant);
            store.getHistory("sig1", 10);
            return null;
        }));
    }

    latch.countDown();
    for (var f : futures) f.get(5, TimeUnit.SECONDS);
    executor.shutdown();

    assertThat(store.getHistory("sig1", 200)).hasSizeGreaterThanOrEqualTo(100);
}
```

- [ ] **Step 2: Run test to verify it fails (or throws ConcurrentModificationException)**

Run: `mvn --batch-mode test -pl agency-core -Dtest=InMemoryPromptVariantStoreTest#concurrentStoreAndGetHistoryDoNotThrow`
Expected: Intermittent failure (ConcurrentModificationException or ArrayIndexOutOfBoundsException)

- [ ] **Step 3: Fix thread safety**

Replace `ArrayList` with `CopyOnWriteArrayList` for history lists. Replace `LinkedHashMap` with `ConcurrentHashMap` for active slots:

```java
public class InMemoryPromptVariantStore implements PromptVariantStore {

    private final Map<String, List<PromptVariant>> history = new ConcurrentHashMap<>();
    private final Map<String, Map<String, PromptVariant>> activeSlots = new ConcurrentHashMap<>();

    @Override
    public void store(PromptVariant variant) {
        history.computeIfAbsent(variant.signatureId(), k -> new CopyOnWriteArrayList<>())
                .add(variant);
    }

    @Override
    public @Nullable PromptVariant getActive(String signatureId, String variantSlot) {
        var slots = activeSlots.get(signatureId);
        return slots != null ? slots.get(variantSlot) : null;
    }

    @Override
    public List<PromptVariant> getHistory(String signatureId, int limit) {
        var entries = history.getOrDefault(signatureId, List.of());
        int size = entries.size();
        int from = Math.max(0, size - limit);
        var snapshot = new ArrayList<>(entries);
        var result = new ArrayList<>(snapshot.subList(from, snapshot.size()));
        Collections.reverse(result);
        return List.copyOf(result);
    }

    @Override
    public void activate(String signatureId, @Nullable String variantId, String variantSlot) {
        if (variantId == null) {
            var slots = activeSlots.get(signatureId);
            if (slots != null) slots.remove(variantSlot);
            return;
        }
        var entries = history.getOrDefault(signatureId, List.of());
        var variant = entries.stream()
                .filter(v -> v.variantId().equals(variantId))
                .reduce((a, b) -> b)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Unknown variant: " + variantId + " for signature: " + signatureId));
        activeSlots.computeIfAbsent(signatureId, k -> new ConcurrentHashMap<>())
                .put(variantSlot, variant);
    }
}
```

- [ ] **Step 4: Run concurrency test**

Run: `mvn --batch-mode test -pl agency-core -Dtest=InMemoryPromptVariantStoreTest`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/optimisation/prompt/runtime/InMemoryPromptVariantStore.java agency-core/src/test/java/io/casehub/agency/optimisation/prompt/runtime/InMemoryPromptVariantStoreTest.java
git commit -m "fix(#570): D11 — make InMemoryPromptVariantStore thread-safe

History lists use CopyOnWriteArrayList for safe concurrent add+iterate.
Active slots use ConcurrentHashMap. getHistory() snapshots before
subList to avoid ConcurrentModificationException.

Refs casehubio/agency#570"
```

### Task 11: C13 — Single A/B slot per SwarmContext

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/swarm/SwarmCoordinatorBuilder.java:96-150`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/swarm/SwarmContext.java` (add slot field)
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/swarm/prompt/SwarmOptimisedFewShotSection.java:40`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/swarm/SwarmCoordinatorBuilderTest.java`

**Interfaces:**
- Consumes: `VariantSelector.selectSlot()`, `SwarmContext`
- Produces: `SwarmContext.variantSlot()` — single slot used by all swarm components

- [ ] **Step 1: Write failing test — builder and few-shot section use same slot**

```java
@Test
void builderAndFewShotSectionUseSameSlot() {
    // Build a topology, extract the SwarmContext, verify the slot is consistent
    var topology = builder.agentProvider(agentProvider)
            .variantSelector(selector)
            .buildTopology();

    // The SwarmContext should carry the selected slot
    assertThat(topology.context().variantSlot()).isNotNull();
}
```

- [ ] **Step 2: Run test to verify it fails**

Expected: FAIL — SwarmContext has no `variantSlot()` method

- [ ] **Step 3: Add `variantSlot` field to SwarmContext**

Use `ide_insert_member` to add a `variantSlot` field (String, nullable) with getter to `SwarmContext`.

- [ ] **Step 4: Select slot once in SwarmCoordinatorBuilder.buildTopology()**

In `buildTopology()`, select the slot once and pass it to SwarmContext:

```java
String variantSlot = variantSelector != null
        ? variantSelector.selectSlot(UUID.randomUUID(), "swarm")
        : "control";
context.setVariantSlot(variantSlot);
```

- [ ] **Step 5: Update SwarmOptimisedFewShotSection to read from SwarmContext**

Replace independent slot selection with reading from context:

```java
var slot = context.variantSlot(); // instead of selector.selectSlot(...)
```

- [ ] **Step 6: Run all swarm tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=SwarmCoordinatorBuilderTest,SwarmOptimisedFewShotSectionTest`
Expected: ALL PASS

- [ ] **Step 7: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/swarm/SwarmCoordinatorBuilder.java agency-core/src/main/java/io/casehub/agency/orchestration/swarm/SwarmContext.java agency-core/src/main/java/io/casehub/agency/orchestration/swarm/prompt/SwarmOptimisedFewShotSection.java agency-core/src/test/java/io/casehub/agency/orchestration/swarm/SwarmCoordinatorBuilderTest.java
git commit -m "fix(#570): C13 — single A/B slot per SwarmContext

Slot selected once during coordinator build, stored in SwarmContext.
SwarmOptimisedFewShotSection reads from context instead of independent
selection. Outcome attribution now matches what was served.

Refs casehubio/agency#570"
```

### Task 12: C14 — SwarmOutcomeRecorder lifecycle management

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/swarm/prompt/SwarmOutcomeRecorder.java` (or SwarmOutcomeMapper)
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/swarm/SwarmCoordinatorBuilder.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/swarm/prompt/SwarmOutcomeRecorderTest.java`

**Interfaces:**
- Consumes: `SwarmOutcomeRecorder.close()` (new)
- Produces: `AutoCloseable` implementation; builder manages lifecycle via `MultiSwarmTopology` teardown

- [ ] **Step 1: Write failing test — recorder deregistered after close**

```java
@Test
void recorderDeregisteredAfterClose() {
    var provider = mock(SwarmPromptOutcomeProvider.class);
    var recorder = new SwarmOutcomeRecorder(provider, variantStore, signatures);

    recorder.close();

    verify(provider).deregister(recorder);
}
```

- [ ] **Step 2: Run test to verify it fails**

Expected: FAIL — `close()` exists but is never called, or deregister not wired

- [ ] **Step 3: Implement AutoCloseable on SwarmOutcomeRecorder**

Ensure `SwarmOutcomeRecorder` implements `AutoCloseable`. Verify `close()` calls `provider.deregister(this)`.

- [ ] **Step 4: Wire lifecycle — builder stores recorder reference, teardown calls close()**

In `SwarmCoordinatorBuilder.buildTopology()`, store the recorder and wire it to topology teardown:

```java
if (outcomeProvider != null) {
    var recorder = new SwarmOutcomeRecorder(outcomeProvider, ...);
    // Register teardown
    topology.addTeardownListener(() -> recorder.close());
}
```

- [ ] **Step 5: Run all swarm tests**

Run: `mvn --batch-mode test -pl agency-core -Dtest=SwarmOutcomeRecorderTest,SwarmCoordinatorBuilderTest`
Expected: ALL PASS

- [ ] **Step 6: Run full build**

Run: `mvn --batch-mode install`
Expected: BUILD SUCCESS

- [ ] **Step 7: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/swarm/prompt/SwarmOutcomeRecorder.java agency-core/src/main/java/io/casehub/agency/orchestration/swarm/SwarmCoordinatorBuilder.java agency-core/src/test/java/io/casehub/agency/orchestration/swarm/prompt/SwarmOutcomeRecorderTest.java
git commit -m "fix(#570): C14 — SwarmOutcomeRecorder lifecycle management

Recorder now deregisters on close(). Builder wires close() to topology
teardown, preventing leaks when multiple swarms are created.

Refs casehubio/agency#570"
```

## References

- [2026-12-07-routing-signal-prompt-opt-design.md] — design spec this plan implements
- [CbrAgentRoutingStrategy.java:99-119] — D6 signal merge loop
- [PredecessorAnalyser.java:32-96] — D21 scoring loop
- [DefaultCbrOutcomeWeights.java:23-28] — D24 weights map
- [LlmTriageHandler.java:107-122] — D20 parseDecision
- [PromptOptimisationBatch.java:59-152] — D4 bootstrap, D12 thrash, D23 safety
- [VariantSelector.java:32-40] — D23 recordOutcome
- [SafetyConfig.java:6-26] — D23 field definitions
- [OptimisedFewShotSection.java:26-31] — D5 render method
- [InMemoryPromptVariantStore.java:14-55] — D11 thread safety
- [InstructionOptimiser.java:45-67] — D13 empty delta
- [SwarmCoordinatorBuilder.java:96-150] — C13 slot selection
- [GitHub #570] — focal issue
- [GitHub #556] — parent audit epic
