# Compile YAML to Canonical Pattern Model — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Focal issue:** #563 — Compile the YAML front end to the canonical pattern model
**Issue group:** #563

**Goal:** Introduce a declarative `PatternModel` record hierarchy in `agency-core` as the canonical model that all front ends (YAML, annotations, Java DSL, engine adapter) compile to, with a single `PatternModelCompiler` that maps `PatternModel` + `AgentResolver` → `ExecutionModel`.

**Architecture:** New sealed `PatternModel` interface with 9 record variants (one per pattern type), each wrapping a `SharedPatternConfig` for the 12 common fields. Strategy configurations are sealed config records (`RoutingModel`, `TerminationModel`, etc.). Agent references are declarative (`AgentModel` with 5 variants), resolved at execution time via an `AgentResolver` SPI. A single `PatternModelCompiler` replaces the broken `PatternCompiler` and the hand-rolled engine adapter parser.

**Tech Stack:** Java 17 records, sealed interfaces, JUnit 5, Mockito, AssertJ

## Global Constraints

- All new types in `agency-core` module — no Jackson/YAML dependency in model types
- `PatternModel` records must support `equals()`/`hashCode()` (record default) for equality testing
- Existing `Patterns.*` builders are unchanged — no breaking changes to live-strategy DSL callers
- `ExpressionEngine` is a provided dependency (`casehub-platform-api`) — guard/predicate compilation uses it
- `AgentProvider` is a provided dependency (`casehub-platform-agent-api`) — LLM-backed strategies use it
- `@Nullable` annotations use `org.jspecify:jspecify`
- Tests are plain JUnit 5 + Mockito — no CDI container

---

## Batch 1: Canonical model foundation

### Task 1: Create PatternModel hierarchy and all model records

**Files:**
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/SharedPatternConfig.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/AgentModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/BranchModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/TaskNodeModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/RoutingModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/TerminationModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/AggregationModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/ActivationModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/DecompositionModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/DecompositionMethodModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/JudgmentModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/TriggerModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/CallerModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/AgreementModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/RetryPolicyModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/GovernanceModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/OversightModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/TrustRoutingModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/CbrRoutingModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/AttestationModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/SwarmConfigModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/TopologyModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/InvocationPolicyModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/DecisionScopeModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/CommunicationModeModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/ExperienceReplayModel.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/AgentResolver.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelTest.java`

**Interfaces:**
- Produces: `PatternModel` sealed interface with 9 variants (Supervisor, Debate, Loop, Parallel, Voting, Conditional, Sequence, Htn, Swarm), each with `patternType()` and `config()` accessors
- Produces: `SharedPatternConfig` record with 12 fields
- Produces: `AgentModel` sealed interface with 5 variants (Worker, Channel, Human, External, Composed)
- Produces: All strategy model sealed interfaces (RoutingModel, TerminationModel, AggregationModel, ActivationModel, DecompositionModel)
- Produces: All supporting records (JudgmentModel, GovernanceModel, CallerModel, BranchModel, TaskNodeModel, etc.)
- Produces: `AgentResolver` `@FunctionalInterface` with `AgentRef resolve(AgentModel agent)`
- Uses: `PatternType` from `io.casehub.agency.orchestration.execution`
- Uses: `FailurePolicy` from `io.casehub.agency.core`
- Uses: `ExhaustionPolicy` from `io.casehub.agency.deliberation.judgment`

- [ ] **Step 1: Write failing test for PatternModel record equality**

```java
package io.casehub.agency.orchestration.model;

import io.casehub.agency.orchestration.execution.PatternType;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PatternModelTest {

    @Test
    void sequenceModelsWithSameConfigAreEqual() {
        var config = new SharedPatternConfig(
            "test", null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("a1"), AgentModel.worker("a2")),
            null, null);

        var model1 = new PatternModel.Sequence(config);
        var model2 = new PatternModel.Sequence(config);

        assertThat(model1).isEqualTo(model2);
        assertThat(model1.patternType()).isEqualTo(PatternType.SEQUENCE);
    }

    @Test
    void debateModelCarriesTypeSpecificFields() {
        var config = new SharedPatternConfig(
            "debate-test", null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("debater1"), AgentModel.worker("debater2")),
            null, null);
        var judge = AgentModel.worker("judge");

        var model = new PatternModel.Debate(config, 5, judge);

        assertThat(model.maxRounds()).isEqualTo(5);
        assertThat(model.judge()).isEqualTo(judge);
        assertThat(model.patternType()).isEqualTo(PatternType.DEBATE);
    }

    @Test
    void agentModelVariantsHaveDistinctEquality() {
        var worker = AgentModel.worker("agent1");
        var external = new AgentModel.External("agent1", null, null, null);

        assertThat(worker).isNotEqualTo(external);
    }

    @Test
    void composedAgentCarriesNestedPattern() {
        var innerConfig = new SharedPatternConfig(
            "inner", null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("inner-agent")), null, null);
        var innerPattern = new PatternModel.Sequence(innerConfig);
        var composed = new AgentModel.Composed("composed", null, null, null, innerPattern);

        assertThat(composed.pattern()).isEqualTo(innerPattern);
    }

    @Test
    void sharedPatternConfigDefensiveCopiesAgentList() {
        var agents = new java.util.ArrayList<>(List.of(AgentModel.worker("a1")));
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            agents, null, null);
        agents.add(AgentModel.worker("a2"));

        assertThat(config.agents()).hasSize(1);
    }

    @Test
    void channelAgentCarriesChannelId() {
        var channel = new AgentModel.Channel("ch-agent", null, null, null, "channel-123");
        assertThat(channel.channelId()).isEqualTo("channel-123");
    }

    @Test
    void strategyModelEqualityWorks() {
        assertThat(new RoutingModel.Sequential()).isEqualTo(new RoutingModel.Sequential());
        assertThat(new TerminationModel.MaxIterations(10))
            .isEqualTo(new TerminationModel.MaxIterations(10));
        assertThat(new TerminationModel.MaxIterations(10))
            .isNotEqualTo(new TerminationModel.MaxIterations(5));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelTest`
Expected: Compilation error — model classes don't exist yet.

- [ ] **Step 3: Create all model record files**

Create the `io.casehub.agency.orchestration.model` package. For each file, the full record definitions are in the design spec at `docs/specs/issue-563-compile-yaml-to-pattern-model/2026-12-04-compile-yaml-to-pattern-model-design.md`, sections §PatternModel hierarchy, §Strategy model hierarchies, §AgentModel hierarchy, and §AgentResolver SPI. Create each file with:

- `PatternModel.java` — sealed interface with 9 record variants (Supervisor, Debate, Loop, Parallel, Voting, Conditional, Sequence, Htn, Swarm), each implementing `patternType()` and `config()`. Import `PatternType` from `io.casehub.agency.orchestration.execution`.
- `SharedPatternConfig.java` — record with 12 nullable fields + `List<AgentModel> agents`. Compact constructor does `agents = List.copyOf(agents)`.
- `AgentModel.java` — sealed interface with 5 record variants (Worker, Channel, Human, External, Composed). Add static factory: `static AgentModel.Worker worker(String name) { return new Worker(name, null, null, null); }`.
- `RoutingModel.java` — sealed interface with 5 variants: Sequential, RoundRobin, FirstMatch(@Nullable String guard), SelectAll, LlmSelected(@Nullable String stateRendererRef).
- `TerminationModel.java` — sealed interface with 11 variants: MaxIterations(int max), GoalReached(String predicate), JudgeConvergence(@Nullable AgentModel judge, int maxIterations), Convergence(double threshold), Deadline(Duration timeout), Composite(List<TerminationModel> conditions), AllAgreed(@Nullable Set<String> resolvedStatuses), Supervisor(String role, @Nullable String signalType), Contested(int maxDisputeRounds), Accepted(), TerminalOutcome().
- `AggregationModel.java` — sealed interface with 4 variants.
- `ActivationModel.java` — sealed interface with 2 variants.
- `DecompositionModel.java` — sealed interface with 8 variants.
- `DecompositionMethodModel.java` — record with 5 fields.
- `JudgmentModel.java` — record: TriggerModel trigger, CallerModel caller, @Nullable String verifierRef, @Nullable AgreementModel agreement, @Nullable RetryPolicyModel retryPolicy.
- `TriggerModel.java` — sealed interface with 4 variants.
- `CallerModel.java` — sealed interface with 3 variants.
- `AgreementModel.java` — sealed interface with 3 variants.
- `RetryPolicyModel.java` — record: int maxRetries, ExhaustionPolicy exhaustionPolicy. Import `ExhaustionPolicy` from `io.casehub.agency.deliberation.judgment`.
- `GovernanceModel.java` — record with 4 nullable fields.
- `OversightModel.java` — record: String classifier, boolean reversible, @Nullable List<String> candidateGroups.
- `TrustRoutingModel.java` — record with 4 double/int fields.
- `CbrRoutingModel.java` — record with 4 double fields.
- `AttestationModel.java` — record: String observer, @Nullable String capabilityTag.
- `BranchModel.java` — record: String condition, AgentModel agent, @Nullable String description.
- `TaskNodeModel.java` — sealed interface with 2 variants: Primitive(name, description, executor), Compound(name, description, subtasks).
- `SwarmConfigModel.java` — record with 7 fields including TopologyModel, InvocationPolicyModel, etc.
- `TopologyModel.java` — sealed interface with 6 variants: Swarm, Hive, Mesh, Many, MultiSwarm, Distributed. Include supporting records: RolePolicyModel, MultiSwarmCoordinationModel, SwarmAgentModel, BudgetModel as static inner records.
- `InvocationPolicyModel.java` — record with 5 fields.
- `DecisionScopeModel.java` — sealed interface with 3 variants.
- `CommunicationModeModel.java` — sealed interface with 4 variants.
- `ExperienceReplayModel.java` — record: int maxTraces, double minSimilarity.
- `AgentResolver.java` — `@FunctionalInterface interface AgentResolver { AgentRef resolve(AgentModel agent); }`.

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelTest`
Expected: All 7 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/
git add agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelTest.java
git commit -m "feat(#563): add PatternModel canonical record hierarchy

Sealed PatternModel with 9 per-topology variants, SharedPatternConfig
composition, AgentModel with 5 variants, all strategy model sealed
interfaces (RoutingModel, TerminationModel, etc.), governance models,
and AgentResolver SPI.

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

### Task 2: Create PatternModelValidator

**Files:**
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/ValidationError.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModelValidator.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelValidatorTest.java`

**Interfaces:**
- Consumes: `PatternModel`, `SharedPatternConfig`, `AgentModel`, all strategy models from Task 1
- Consumes: `AgentResolver` from Task 1
- Produces: `PatternModelValidator` with two overloads: `validate(PatternModel)` for structural validation, `validate(PatternModel, AgentResolver)` for structural + resolution validation
- Produces: `ValidationError` record: `String field, String message`

- [ ] **Step 1: Write failing tests for validation (E19 regression)**

```java
package io.casehub.agency.orchestration.model;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PatternModelValidatorTest {

    private final PatternModelValidator validator = new PatternModelValidator();

    @Test
    void rejectsConditionalWithoutBranches() {
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("a")), null, null);
        var model = new PatternModel.Conditional(config, List.of(), null);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("branches")
            && e.message().contains("non-empty"));
    }

    @Test
    void rejectsHtnWithoutRootTask() {
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("a")), null, null);
        var model = new PatternModel.Htn(config, null);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("rootTask")
            && e.message().contains("required"));
    }

    @Test
    void rejectsDebateWithZeroMaxRounds() {
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("a"), AgentModel.worker("b")), null, null);
        var model = new PatternModel.Debate(config, 0, null);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("maxRounds")
            && e.message().contains("positive"));
    }

    @Test
    void rejectsLoopWithZeroMaxIterations() {
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("a")), null, null);
        var model = new PatternModel.Loop(config, 0, null);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("maxIterations")
            && e.message().contains("positive"));
    }

    @Test
    void rejectsEmptyAgentList() {
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            List.of(), null, null);
        var model = new PatternModel.Sequence(config);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("agents")
            && e.message().contains("non-empty"));
    }

    @Test
    void rejectsNegativeMaxIterationsInTermination() {
        var config = new SharedPatternConfig(null, null, null,
            new TerminationModel.MaxIterations(-1),
            null, null, null, null, null,
            List.of(AgentModel.worker("a")), null, null);
        var model = new PatternModel.Sequence(config);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("termination")
            && e.message().contains("positive"));
    }

    @Test
    void validModelProducesNoErrors() {
        var config = new SharedPatternConfig("valid", null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("a"), AgentModel.worker("b")), null, null);
        var model = new PatternModel.Sequence(config);

        var errors = validator.validate(model);

        assertThat(errors).isEmpty();
    }

    @Test
    void rejectsJudgeConvergenceWithNullJudgeOnNonDebate() {
        var config = new SharedPatternConfig(null, null, null,
            new TerminationModel.JudgeConvergence(null, 10),
            null, null, null, null, null,
            List.of(AgentModel.worker("a")), null, null);
        var model = new PatternModel.Sequence(config);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("judge")
            && e.message().contains("required"));
    }

    @Test
    void allowsJudgeConvergenceWithNullJudgeOnDebate() {
        var judge = AgentModel.worker("judge");
        var config = new SharedPatternConfig(null, null, null,
            new TerminationModel.JudgeConvergence(null, 10),
            null, null, null, null, null,
            List.of(AgentModel.worker("a"), AgentModel.worker("b")), null, null);
        var model = new PatternModel.Debate(config, 5, judge);

        var errors = validator.validate(model);

        assertThat(errors).noneMatch(e -> e.field().contains("judge"));
    }

    @Test
    void resolutionValidationRejectsUnresolvableAgent() {
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("unknown")), null, null);
        var model = new PatternModel.Sequence(config);
        AgentResolver failingResolver = agent -> {
            throw new IllegalArgumentException("Unknown agent: " + agent.name());
        };

        var errors = validator.validate(model, failingResolver);

        assertThat(errors).anyMatch(e -> e.field().contains("agents[0]")
            && e.message().contains("unknown"));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelValidatorTest`
Expected: Compilation error — `PatternModelValidator` and `ValidationError` don't exist yet.

- [ ] **Step 3: Create ValidationError record**

```java
package io.casehub.agency.orchestration.model;

public record ValidationError(String field, String message) {
    public ValidationError {
        java.util.Objects.requireNonNull(field);
        java.util.Objects.requireNonNull(message);
    }
}
```

- [ ] **Step 4: Create PatternModelValidator**

```java
package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class PatternModelValidator {

    public List<ValidationError> validate(PatternModel model) {
        var errors = new ArrayList<ValidationError>();
        validateSharedConfig(model.config(), errors);
        validatePatternSpecific(model, errors);
        validateTermination(model.config().termination(), model, errors);
        return List.copyOf(errors);
    }

    public List<ValidationError> validate(PatternModel model, AgentResolver resolver) {
        var errors = new ArrayList<>(validate(model));
        validateAgentResolution(model.config().agents(), resolver, errors);
        return List.copyOf(errors);
    }

    private void validateSharedConfig(SharedPatternConfig config, List<ValidationError> errors) {
        if (config.agents().isEmpty()) {
            errors.add(new ValidationError("config.agents", "agents list must be non-empty"));
        }
    }

    private void validatePatternSpecific(PatternModel model, List<ValidationError> errors) {
        switch (model) {
            case PatternModel.Conditional c -> {
                if (c.branches().isEmpty()) {
                    errors.add(new ValidationError("branches", "branches must be non-empty for Conditional pattern"));
                }
            }
            case PatternModel.Htn h -> {
                if (h.rootTask() == null) {
                    errors.add(new ValidationError("rootTask", "rootTask is required for Htn pattern"));
                }
            }
            case PatternModel.Debate d -> {
                if (d.maxRounds() <= 0) {
                    errors.add(new ValidationError("maxRounds", "maxRounds must be positive"));
                }
            }
            case PatternModel.Loop l -> {
                if (l.maxIterations() <= 0) {
                    errors.add(new ValidationError("maxIterations", "maxIterations must be positive"));
                }
            }
            default -> {}
        }
    }

    private void validateTermination(@Nullable TerminationModel termination,
                                     PatternModel model, List<ValidationError> errors) {
        if (termination == null) return;
        switch (termination) {
            case TerminationModel.MaxIterations m -> {
                if (m.max() <= 0) {
                    errors.add(new ValidationError("termination.maxIterations", "max must be positive"));
                }
            }
            case TerminationModel.JudgeConvergence jc -> {
                if (jc.judge() == null && !(model instanceof PatternModel.Debate)) {
                    errors.add(new ValidationError("termination.judge",
                        "judge is required for JudgeConvergence on non-Debate patterns"));
                }
                if (jc.maxIterations() <= 0) {
                    errors.add(new ValidationError("termination.maxIterations",
                        "maxIterations must be positive"));
                }
            }
            case TerminationModel.Composite c -> {
                for (var sub : c.conditions()) {
                    validateTermination(sub, model, errors);
                }
            }
            default -> {}
        }
    }

    private void validateAgentResolution(List<AgentModel> agents, AgentResolver resolver,
                                         List<ValidationError> errors) {
        for (int i = 0; i < agents.size(); i++) {
            var agent = agents.get(i);
            try {
                resolver.resolve(agent);
            } catch (Exception e) {
                errors.add(new ValidationError("agents[" + i + "]",
                    "cannot resolve agent '" + agent.name() + "': " + e.getMessage()));
            }
            if (agent instanceof AgentModel.Composed composed) {
                var subErrors = validate(composed.pattern());
                errors.addAll(subErrors);
            }
        }
    }
}
```

- [ ] **Step 5: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelValidatorTest`
Expected: All 10 tests PASS.

- [ ] **Step 6: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/ValidationError.java
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModelValidator.java
git add agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelValidatorTest.java
git commit -m "feat(#563): add PatternModelValidator with structural + resolution validation

Fixes E19 — descriptive validation errors instead of NPE/ClassCastException.
Validates required fields, positive parameters, pattern-specific invariants,
composed agent recursion, and optional agent resolution.

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

## Batch 2: Compilation pipeline

### Task 3: Create PatternModelCompiler

**Files:**
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModelCompiler.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelCompilerTest.java`

**Interfaces:**
- Consumes: `PatternModel`, `SharedPatternConfig`, all strategy models, `AgentModel`, `AgentResolver` from Task 1
- Consumes: `ExecutionModel` from `io.casehub.agency.orchestration.execution`
- Consumes: `RoutingStrategy` impls from `io.casehub.agency.orchestration.routing`
- Consumes: `TerminationCondition` impls from `io.casehub.agency.orchestration.termination`
- Consumes: `AggregationStrategy` impls from `io.casehub.agency.orchestration.aggregation`
- Consumes: `ActivationRule` impls from `io.casehub.agency.orchestration.activation`
- Consumes: `DecompositionStrategy` impls from `io.casehub.agency.orchestration.decomposition`
- Consumes: `ExpressionEngine` from `io.casehub.platform.api.expression` (provided)
- Consumes: `AgentProvider` from `io.casehub.platform.agent.api` (provided)
- Produces: `PatternModelCompiler` with `ExecutionModel<?> compile(PatternModel, AgentResolver)`

- [ ] **Step 1: Write failing tests for compilation of each pattern type**

```java
package io.casehub.agency.orchestration.model;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.casehub.agency.orchestration.execution.PatternType;
import io.casehub.agency.orchestration.routing.SequentialRouting;
import io.casehub.agency.orchestration.routing.RoundRobinRouting;
import io.casehub.agency.orchestration.routing.SelectAllRouting;
import io.casehub.agency.orchestration.aggregation.CollectAll;
import io.casehub.agency.orchestration.aggregation.MajorityVote;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PatternModelCompilerTest {

    private PatternModelCompiler compiler;
    private AgentResolver testResolver;

    @BeforeEach
    void setUp() {
        compiler = new PatternModelCompiler(null, null);
        testResolver = agent -> AgentRef.external(agent.name(),
            ctx -> CompletableFuture.completedFuture(AgentResult.success("result-" + agent.name(), ctx)));
    }

    @Test
    void compilesSequenceWithCorrectDefaults() {
        var config = config(List.of(AgentModel.worker("a"), AgentModel.worker("b")));
        var model = new PatternModel.Sequence(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.patternType()).isEqualTo(PatternType.SEQUENCE);
        assertThat(em.routing()).isInstanceOf(SequentialRouting.class);
        assertThat(em.aggregation()).isInstanceOf(PassThrough.class);
        assertThat(em.decomposition()).isInstanceOf(IdentityDecomposition.class);
        assertThat(em.candidateSupplier().get()).hasSize(2);
    }

    @Test
    void compilesDebateWithCorrectDefaults() {
        var config = config(List.of(AgentModel.worker("d1"), AgentModel.worker("d2")));
        var model = new PatternModel.Debate(config, 5, AgentModel.worker("judge"));

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.patternType()).isEqualTo(PatternType.DEBATE);
        assertThat(em.routing()).isInstanceOf(RoundRobinRouting.class);
        assertThat(em.aggregation()).isInstanceOf(CollectAll.class);
    }

    @Test
    void compilesVotingWithMajorityVote() {
        var config = config(List.of(AgentModel.worker("v1"), AgentModel.worker("v2"), AgentModel.worker("v3")));
        var model = new PatternModel.Voting(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.patternType()).isEqualTo(PatternType.VOTING);
        assertThat(em.routing()).isInstanceOf(SelectAllRouting.class);
        assertThat(em.aggregation()).isInstanceOf(MajorityVote.class);
    }

    @Test
    void compilesParallelWithSelectAllAndCollectAll() {
        var config = config(List.of(AgentModel.worker("p1"), AgentModel.worker("p2")));
        var model = new PatternModel.Parallel(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.routing()).isInstanceOf(SelectAllRouting.class);
        assertThat(em.aggregation()).isInstanceOf(CollectAll.class);
    }

    @Test
    void resolvesAgentsViaResolver() {
        var config = config(List.of(AgentModel.worker("real-agent")));
        var model = new PatternModel.Sequence(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        var candidates = em.candidateSupplier().get();
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).agent()).isInstanceOf(AgentRef.ExternalAgent.class);
        assertThat(candidates.get(0).agent().name()).isEqualTo("real-agent");
    }

    @Test
    void explicitRoutingOverridesDefault() {
        var config = new SharedPatternConfig(null, null,
            new RoutingModel.RoundRobin(), null, null, null, null, null, null,
            List.of(AgentModel.worker("a"), AgentModel.worker("b")), null, null);
        var model = new PatternModel.Sequence(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.routing()).isInstanceOf(RoundRobinRouting.class);
    }

    @Test
    void unresolvableAgentThrows() {
        var config = config(List.of(AgentModel.worker("missing")));
        var model = new PatternModel.Sequence(config);
        AgentResolver failing = agent -> { throw new IllegalArgumentException("not found: " + agent.name()); };

        assertThatThrownBy(() -> compiler.compile(model, failing))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("missing");
    }

    @Test
    void compilesComposedAgentRecursively() {
        var innerConfig = config(List.of(AgentModel.worker("inner")));
        var innerPattern = new PatternModel.Sequence(innerConfig);
        var composed = new AgentModel.Composed("composed", null, null, null, innerPattern);
        var outerConfig = config(List.of(composed));
        var model = new PatternModel.Sequence(outerConfig);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        var candidates = em.candidateSupplier().get();
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).agent()).isInstanceOf(AgentRef.ComposedAgent.class);
    }

    private SharedPatternConfig config(List<AgentModel> agents) {
        return new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            agents, null, null);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelCompilerTest`
Expected: Compilation error — `PatternModelCompiler` doesn't exist yet.

- [ ] **Step 3: Create PatternModelCompiler**

Create `PatternModelCompiler.java` implementing the compilation logic from the spec's §PatternModelCompiler section. The compiler:

1. Takes `@Nullable ExpressionEngine` and `@Nullable AgentProvider` in constructor
2. `compile(PatternModel, AgentResolver)` method:
   - Resolves each `AgentModel` via the resolver (Composed agents recursively compile their nested PatternModel → ComposedAgent)
   - Builds `List<RoutingCandidate>` from resolved agents
   - Applies pattern-type defaults from the default strategy table when config fields are null
   - Instantiates live strategy objects from sealed config records via exhaustive switch
   - For Conditional with branches: compiles branch conditions via ExpressionEngine, constructs branch-evaluating routing (see spec §Conditional branch compilation)
   - For Loop with exitCondition: composes exit condition with termination via OR semantics (see spec §Loop exitCondition composition)
   - For Debate: uses maxRounds for default termination; resolves judge agent
   - Constructs `ExecutionModel` with all fields populated

Key implementation details:
- `resolveRouting(RoutingModel, PatternModel, List<RoutingCandidate>, AgentResolver)` — exhaustive switch on RoutingModel variants
- `resolveTermination(TerminationModel, PatternModel, AgentResolver)` — exhaustive switch; Deadline uses Duration (anchored at execution time, not compile time — fixes E17)
- `resolveAggregation(AggregationModel)` — exhaustive switch
- `resolveActivation(ActivationModel)` — exhaustive switch
- `resolveDecomposition(DecompositionModel)` — exhaustive switch
- `resolveJudgment(JudgmentModel, AgentResolver)` — resolves caller agent names to CallerRef (fixes E7); see spec §Judgment caller resolution
- Default `candidateSupplier` wraps resolved candidates: `() -> resolvedCandidates`
- Default `backend` is null, `listeners` is `List.of()`, `task` defaults to `"execution"`

- [ ] **Step 4: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelCompilerTest`
Expected: All 8 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModelCompiler.java
git add agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelCompilerTest.java
git commit -m "feat(#563): add PatternModelCompiler — single PatternModel → ExecutionModel path

Compiles all 9 pattern types with correct defaults, resolves agents
via AgentResolver SPI, composes Loop exitCondition with OR semantics,
builds branch-evaluating routing for Conditional, resolves judgment
callers to non-null CallerRef (fixes E7). Deadline anchored at
execution time (fixes E17).

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

### Task 4: Create PatternModels declarative builder DSL

**Files:**
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModels.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/AbstractPatternModelBuilder.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/DebateModelBuilder.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/LoopModelBuilder.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/ConditionalModelBuilder.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/HtnModelBuilder.java`
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/model/SwarmModelBuilder.java`
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelsTest.java`

**Interfaces:**
- Consumes: `PatternModel`, `SharedPatternConfig`, `AgentModel`, all strategy models from Task 1
- Produces: `PatternModels` entry point with static factory methods: `supervisor()`, `debate()`, `loop()`, `parallel()`, `voting()`, `conditional()`, `sequence()`, `htn()`, `swarm()`
- Each builder has `agents(AgentModel...)`, `routing(RoutingModel)`, `termination(TerminationModel)`, `aggregation(AggregationModel)`, `activation(ActivationModel)`, `task(String)`, `judgment(JudgmentModel)`, `governance(GovernanceModel)`, `build()`
- Type-specific builders add fields: `DebateModelBuilder.maxRounds(int)`, `DebateModelBuilder.judge(AgentModel)`, `LoopModelBuilder.maxIterations(int)`, etc.

- [ ] **Step 1: Write failing test for builders**

```java
package io.casehub.agency.orchestration.model;

import io.casehub.agency.orchestration.execution.PatternType;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class PatternModelsTest {

    @Test
    void sequenceBuilderProducesCorrectModel() {
        PatternModel model = PatternModels.sequence()
            .agents(AgentModel.worker("a"), AgentModel.worker("b"))
            .task("test-task")
            .build();

        assertThat(model).isInstanceOf(PatternModel.Sequence.class);
        assertThat(model.patternType()).isEqualTo(PatternType.SEQUENCE);
        assertThat(model.config().agents()).hasSize(2);
        assertThat(model.config().task()).isEqualTo("test-task");
    }

    @Test
    void debateBuilderSetsTypeSpecificFields() {
        var judge = AgentModel.worker("judge");
        PatternModel model = PatternModels.debate()
            .agents(AgentModel.worker("d1"), AgentModel.worker("d2"))
            .maxRounds(7)
            .judge(judge)
            .build();

        assertThat(model).isInstanceOf(PatternModel.Debate.class);
        var debate = (PatternModel.Debate) model;
        assertThat(debate.maxRounds()).isEqualTo(7);
        assertThat(debate.judge()).isEqualTo(judge);
    }

    @Test
    void loopBuilderSetsMaxIterationsAndExitCondition() {
        PatternModel model = PatternModels.loop()
            .agents(AgentModel.worker("l1"))
            .maxIterations(20)
            .exitCondition(new TerminationModel.GoalReached("done == true"))
            .build();

        assertThat(model).isInstanceOf(PatternModel.Loop.class);
        var loop = (PatternModel.Loop) model;
        assertThat(loop.maxIterations()).isEqualTo(20);
        assertThat(loop.exitCondition()).isNotNull();
    }

    @Test
    void conditionalBuilderSetsBranches() {
        PatternModel model = PatternModels.conditional()
            .agents(AgentModel.worker("c1"))
            .branch("x > 10", AgentModel.worker("high"), "high value")
            .branch("x <= 10", AgentModel.worker("low"), null)
            .defaultAgent(AgentModel.worker("fallback"))
            .build();

        assertThat(model).isInstanceOf(PatternModel.Conditional.class);
        var cond = (PatternModel.Conditional) model;
        assertThat(cond.branches()).hasSize(2);
        assertThat(cond.defaultAgent()).isNotNull();
    }

    @Test
    void builderSupportsExplicitStrategyOverrides() {
        PatternModel model = PatternModels.sequence()
            .agents(AgentModel.worker("a"))
            .routing(new RoutingModel.RoundRobin())
            .termination(new TerminationModel.MaxIterations(50))
            .aggregation(new AggregationModel.CollectAll())
            .build();

        assertThat(model.config().routing()).isEqualTo(new RoutingModel.RoundRobin());
        assertThat(model.config().termination()).isEqualTo(new TerminationModel.MaxIterations(50));
        assertThat(model.config().aggregation()).isEqualTo(new AggregationModel.CollectAll());
    }

    @Test
    void twoIdenticalBuilderCallsProduceEqualModels() {
        var model1 = PatternModels.debate()
            .agents(AgentModel.worker("d1"), AgentModel.worker("d2"))
            .maxRounds(5)
            .judge(AgentModel.worker("j"))
            .build();

        var model2 = PatternModels.debate()
            .agents(AgentModel.worker("d1"), AgentModel.worker("d2"))
            .maxRounds(5)
            .judge(AgentModel.worker("j"))
            .build();

        assertThat(model1).isEqualTo(model2);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelsTest`
Expected: Compilation error.

- [ ] **Step 3: Create the builder hierarchy**

Create `AbstractPatternModelBuilder<B>` with shared fields (agents, routing, termination, aggregation, activation, decomposition, failurePolicy, task, judgment, governance, name, description) and `buildConfig()` → `SharedPatternConfig`.

Create type-specific builders: `DebateModelBuilder` (adds `maxRounds`, `judge`), `LoopModelBuilder` (adds `maxIterations`, `exitCondition`), `ConditionalModelBuilder` (adds `branch()`, `defaultAgent`), `HtnModelBuilder` (adds `rootTask`), `SwarmModelBuilder` (adds swarm config fields).

Create `PatternModels` entry point with static factory methods that return the appropriate builder. Simple patterns (Sequence, Parallel, Voting, Supervisor) use `AbstractPatternModelBuilder` directly with a lambda `build()` override.

- [ ] **Step 4: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelsTest`
Expected: All 6 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModels.java
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/AbstractPatternModelBuilder.java
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/DebateModelBuilder.java
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/LoopModelBuilder.java
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/ConditionalModelBuilder.java
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/HtnModelBuilder.java
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/SwarmModelBuilder.java
git add agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelsTest.java
git commit -m "feat(#563): add PatternModels declarative builder DSL

New builder API producing PatternModel records. PatternModels.debate(),
.sequence(), .loop(), etc. with type-specific fluent methods.
Parallel to existing Patterns.* builders (which remain unchanged).

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

## Batch 3: YAML front end + equality tests

### Task 5: Create PatternDefinitionMapper

**Files:**
- Create: `agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/PatternDefinitionMapper.java`
- Modify: `agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/PatternCompiler.java` — change `compile()` to return `PatternModel` via `PatternDefinitionMapper.map()`
- Test: `agentic-yaml/src/test/java/io/casehub/agency/agentic/yaml/compiler/PatternDefinitionMapperTest.java`

**Interfaces:**
- Consumes: `PatternDefinition` (all 9 variants) from `io.casehub.agency.agentic.yaml.spec`
- Consumes: `AgentRefSpec` (5 variants) from `io.casehub.agency.agentic.yaml.spec`
- Consumes: `RoutingSpec`, `TerminationSpec`, `AggregationSpec`, `ActivationSpec`, `DecompositionSpec` from spec package
- Consumes: `PatternModel`, `SharedPatternConfig`, `AgentModel`, all strategy models from Task 1
- Produces: `PatternDefinitionMapper` with static `PatternModel map(PatternDefinition)`
- Produces: Updated `PatternCompiler.compile()` returning `PatternModel` instead of `ExecutionModel`

- [ ] **Step 1: Write failing tests for mapping PatternDefinition → PatternModel**

```java
package io.casehub.agency.agentic.yaml.compiler;

import io.casehub.agency.agentic.yaml.spec.*;
import io.casehub.agency.orchestration.model.*;
import io.casehub.agency.orchestration.execution.PatternType;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PatternDefinitionMapperTest {

    @Test
    void mapsSequenceDefinitionToPatternModel() {
        var agents = List.of(new AgentRefSpec.Worker("a1", null, null, null),
                             new AgentRefSpec.Worker("a2", null, null, null));
        var def = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model).isInstanceOf(PatternModel.Sequence.class);
        assertThat(model.config().agents()).hasSize(2);
        assertThat(model.config().agents().get(0)).isInstanceOf(AgentModel.Worker.class);
        assertThat(model.config().agents().get(0).name()).isEqualTo("a1");
    }

    @Test
    void mapsDebateDefinitionWithJudgeAndMaxRounds() {
        var agents = List.of(new AgentRefSpec.Worker("d1", null, null, null),
                             new AgentRefSpec.Worker("d2", null, null, null));
        var judge = new AgentRefSpec.Worker("judge", null, null, null);
        var def = new PatternDefinition.Debate(null, null, null, null, null, null,
            null, null, null, agents, null, null, judge, 7);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model).isInstanceOf(PatternModel.Debate.class);
        var debate = (PatternModel.Debate) model;
        assertThat(debate.maxRounds()).isEqualTo(7);
        assertThat(debate.judge()).isNotNull();
        assertThat(debate.judge().name()).isEqualTo("judge");
    }

    @Test
    void mapsChannelAgentWithChannelId() {
        var agents = List.of(new AgentRefSpec.Channel("ch", null, null, null, "chan-123"));
        var def = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        var agent = model.config().agents().get(0);
        assertThat(agent).isInstanceOf(AgentModel.Channel.class);
        assertThat(((AgentModel.Channel) agent).channelId()).isEqualTo("chan-123");
    }

    @Test
    void mapsComposedAgentRecursively() {
        var innerAgents = List.of(new AgentRefSpec.Worker("inner", null, null, null));
        var inner = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, innerAgents, null, null);
        var composed = new AgentRefSpec.Composed("comp", null, null, null, inner);
        var agents = List.of(composed);
        var def = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        var agent = model.config().agents().get(0);
        assertThat(agent).isInstanceOf(AgentModel.Composed.class);
        assertThat(((AgentModel.Composed) agent).pattern()).isInstanceOf(PatternModel.Sequence.class);
    }

    @Test
    void mapsRoutingSpecToRoutingModel() {
        var agents = List.of(new AgentRefSpec.Worker("a", null, null, null));
        var routing = new RoutingSpec.RoundRobin();
        var def = new PatternDefinition.Sequence(null, null, routing, null, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model.config().routing()).isEqualTo(new RoutingModel.RoundRobin());
    }

    @Test
    void mapsGovernanceFields() {
        var agents = List.of(new AgentRefSpec.Worker("a", null, null, null));
        var governance = new GovernanceSpec(
            new GovernanceSpec.OversightSpec("classifier-name", true, null),
            null, null, null);
        var def = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, agents, null, governance);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model.config().governance()).isNotNull();
        assertThat(model.config().governance().oversight()).isNotNull();
        assertThat(model.config().governance().oversight().classifier()).isEqualTo("classifier-name");
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agentic-yaml -Dtest=PatternDefinitionMapperTest`
Expected: Compilation error — `PatternDefinitionMapper` doesn't exist.

- [ ] **Step 3: Create PatternDefinitionMapper**

Create `PatternDefinitionMapper.java` with static `map(PatternDefinition) → PatternModel`. The mapper uses exhaustive switch on `PatternDefinition` variants and delegates to private helper methods:

- `mapAgent(AgentRefSpec) → AgentModel` — exhaustive switch on 5 variants (Worker→Worker, Channel→Channel, Human→Human, External→External, Composed→Composed with recursive `map()` on the nested pattern)
- `mapRouting(@Nullable RoutingSpec) → @Nullable RoutingModel` — maps each RoutingSpec variant to its RoutingModel counterpart
- `mapTermination(@Nullable TerminationSpec) → @Nullable TerminationModel` — maps each TerminationSpec variant
- `mapAggregation(@Nullable AggregationSpec) → @Nullable AggregationModel`
- `mapActivation(@Nullable ActivationSpec) → @Nullable ActivationModel`
- `mapDecomposition(@Nullable DecompositionSpec) → @Nullable DecompositionModel`
- `mapJudgment(@Nullable JudgmentSpec) → @Nullable JudgmentModel`
- `mapGovernance(@Nullable GovernanceSpec) → @Nullable GovernanceModel`
- `buildConfig(PatternDefinition) → SharedPatternConfig` — extracts common fields from any variant

- [ ] **Step 4: Update PatternCompiler.compile() to return PatternModel**

Change `PatternCompiler.compile()` to delegate to `PatternDefinitionMapper.map()`. The existing method body is replaced.

- [ ] **Step 5: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl agentic-yaml -Dtest=PatternDefinitionMapperTest`
Expected: All 6 tests PASS.

Also run existing tests to verify no regressions:
Run: `mvn --batch-mode test -pl agentic-yaml`
Expected: All existing tests PASS (the return type change may require test updates — fix any that relied on `ExecutionModel` return type).

- [ ] **Step 6: Commit**

```bash
git add agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/PatternDefinitionMapper.java
git add agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/PatternCompiler.java
git add agentic-yaml/src/test/java/io/casehub/agency/agentic/yaml/compiler/PatternDefinitionMapperTest.java
git commit -m "feat(#563): add PatternDefinitionMapper — YAML PatternDefinition → PatternModel

Maps all 9 PatternDefinition variants, 5 AgentRefSpec variants, all
strategy specs, governance fields, and composed agents recursively.
PatternCompiler.compile() now returns PatternModel.

Fixes E11 — all YAML-parsed fields are now mapped to the canonical model.

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

### Task 6: Fix JSON schema (E12)

**Files:**
- Modify: `agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/schema/AgencySchemaGenerator.java`
- Modify: `agentic-yaml/src/test/resources/schema/pattern-spec-schema.json` — regenerate baseline
- Modify: `agentic-yaml/src/test/java/io/casehub/agency/agentic/yaml/schema/SchemaDriftTest.java` — add Jackson round-trip validation
- Test: `agentic-yaml/src/test/java/io/casehub/agency/agentic/yaml/schema/SchemaRoundTripTest.java`

**Interfaces:**
- Consumes: `AgencySchemaGenerator` (existing)
- Consumes: `PatternDefinition` and Jackson `ObjectMapper` for round-trip
- Produces: Fixed schema with kebab-case discriminators matching Jackson `@JsonSubTypes` names
- Produces: `SchemaRoundTripTest` that validates YAML → deserialise → serialise → re-deserialise equality

- [ ] **Step 1: Write failing round-trip test**

```java
package io.casehub.agency.agentic.yaml.schema;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import java.io.IOException;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;

class SchemaRoundTripTest {

    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory())
        .findAndRegisterModules();

    static Stream<String> yamlExamples() {
        return Stream.of(
            "examples/sequence.yaml",
            "examples/debate.yaml",
            "examples/voting.yaml"
        );
    }

    @ParameterizedTest
    @MethodSource("yamlExamples")
    void yamlRoundTripsWithJackson(String yamlPath) throws IOException {
        var input = getClass().getClassLoader().getResourceAsStream(yamlPath);
        var definition = mapper.readValue(input, PatternDefinition.class);
        var serialised = mapper.writeValueAsString(definition);
        var reparsed = mapper.readValue(serialised, PatternDefinition.class);

        assertThat(reparsed).isEqualTo(definition);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl agentic-yaml -Dtest=SchemaRoundTripTest`
Expected: FAIL — either example files missing or discriminator mismatch.

- [ ] **Step 3: Fix AgencySchemaGenerator discriminator values**

Open `AgencySchemaGenerator.java`. Find where discriminator values are generated for `@JsonSubTypes`. Ensure the generated values match the kebab-case names in `@JsonSubTypes(name = "...")` annotations, not Java camelCase names. Fix `unevaluatedProperties` handling to allow kebab-case aliases.

- [ ] **Step 4: Create example YAML files and regenerate schema baseline**

Create minimal YAML example files under `agentic-yaml/src/test/resources/examples/` for sequence, debate, and voting patterns. Regenerate schema baseline:

Run: `mvn --batch-mode test -pl agentic-yaml -Dschema.update`

- [ ] **Step 5: Run all agentic-yaml tests**

Run: `mvn --batch-mode test -pl agentic-yaml`
Expected: All tests PASS including SchemaDriftTest and SchemaRoundTripTest.

- [ ] **Step 6: Commit**

```bash
git add agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/schema/AgencySchemaGenerator.java
git add agentic-yaml/src/test/resources/schema/pattern-spec-schema.json
git add agentic-yaml/src/test/resources/examples/
git add agentic-yaml/src/test/java/io/casehub/agency/agentic/yaml/schema/SchemaRoundTripTest.java
git commit -m "fix(#563): align JSON schema discriminators with Jackson kebab-case

Schema generator now produces kebab-case discriminator values matching
Jackson @JsonSubTypes names. SchemaDriftTest validates against Jackson
round-trip. Example YAML files for regression.

Fixes E12.

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

### Task 7: Equality tests — YAML and DSL produce equal PatternModel

**Files:**
- Test: `agentic-yaml/src/test/java/io/casehub/agency/agentic/yaml/compiler/PatternModelEqualityTest.java`

**Interfaces:**
- Consumes: `PatternDefinitionMapper.map()` from Task 5
- Consumes: `PatternModels.*` builders from Task 4
- Consumes: `PatternDefinition` Jackson deserialization from YAML

- [ ] **Step 1: Write parameterised equality test**

```java
package io.casehub.agency.agentic.yaml.compiler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import io.casehub.agency.orchestration.model.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.io.IOException;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;

class PatternModelEqualityTest {

    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory())
        .findAndRegisterModules();

    static Stream<Arguments> patternTypes() {
        return Stream.of(
            Arguments.of("examples/sequence.yaml",
                (Supplier<PatternModel>) () -> PatternModels.sequence()
                    .agents(AgentModel.worker("a1"), AgentModel.worker("a2"))
                    .build()),
            Arguments.of("examples/debate.yaml",
                (Supplier<PatternModel>) () -> PatternModels.debate()
                    .agents(AgentModel.worker("debater1"), AgentModel.worker("debater2"))
                    .judge(AgentModel.worker("judge"))
                    .maxRounds(5)
                    .build()),
            Arguments.of("examples/voting.yaml",
                (Supplier<PatternModel>) () -> PatternModels.voting()
                    .agents(AgentModel.worker("voter1"), AgentModel.worker("voter2"),
                            AgentModel.worker("voter3"))
                    .build())
        );
    }

    @ParameterizedTest
    @MethodSource("patternTypes")
    void yamlAndDslProduceEqualModels(String yamlFile, Supplier<PatternModel> dslBuilder)
            throws IOException {
        var input = getClass().getClassLoader().getResourceAsStream(yamlFile);
        var definition = mapper.readValue(input, PatternDefinition.class);
        PatternModel fromYaml = PatternDefinitionMapper.map(definition);
        PatternModel fromDsl = dslBuilder.get();

        assertThat(fromYaml).isEqualTo(fromDsl);
    }
}
```

- [ ] **Step 2: Create matching YAML example files**

Ensure the YAML files in `agentic-yaml/src/test/resources/examples/` produce the exact same `PatternModel` as the DSL calls above. Each file must list agents in the same order with the same names and fields.

- [ ] **Step 3: Run test to verify it passes**

Run: `mvn --batch-mode test -pl agentic-yaml -Dtest=PatternModelEqualityTest`
Expected: All 3 tests PASS — YAML and DSL produce equal `PatternModel` instances.

- [ ] **Step 4: Commit**

```bash
git add agentic-yaml/src/test/java/io/casehub/agency/agentic/yaml/compiler/PatternModelEqualityTest.java
git add agentic-yaml/src/test/resources/examples/
git commit -m "test(#563): equality tests — YAML and DSL produce equal PatternModel

Parameterised test verifying that PatternDefinitionMapper.map(yamlDef)
equals PatternModels.debate().build() (etc.) for sequence, debate, and
voting patterns. Core acceptance criterion.

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

## Batch 4: Remaining front ends + integration

### Task 8: Create PatternDescriptorMapper (annotations)

**Files:**
- Create: `annotations/runtime/src/main/java/io/casehub/agency/annotations/runtime/PatternDescriptorMapper.java`
- Test: `annotations/runtime/src/test/java/io/casehub/agency/annotations/runtime/PatternDescriptorMapperTest.java`

**Interfaces:**
- Consumes: `PatternDescriptor` (PatternType + Map<String, Object> attributes + List<AgentParticipant>) from annotations/runtime
- Consumes: `PatternModel`, `SharedPatternConfig`, `AgentModel` from Task 1
- Produces: `PatternDescriptorMapper` with static `PatternModel map(PatternDescriptor)`

- [ ] **Step 1: Write failing tests**

```java
package io.casehub.agency.annotations.runtime;

import io.casehub.agency.orchestration.model.*;
import io.casehub.agency.orchestration.execution.PatternType;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class PatternDescriptorMapperTest {

    @Test
    void mapsDebateDescriptorWithMaxRoundsAttribute() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("d1", null, "debater", null, false),
            new PatternDescriptor.AgentParticipant("d2", null, "debater", null, false),
            new PatternDescriptor.AgentParticipant("j", null, "judge", null, true));
        var descriptor = new PatternDescriptor(PatternType.DEBATE,
            Map.of("maxRounds", 7), participants, "myBean");

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        assertThat(model).isInstanceOf(PatternModel.Debate.class);
        var debate = (PatternModel.Debate) model;
        assertThat(debate.maxRounds()).isEqualTo(7);
        assertThat(debate.judge()).isNotNull();
        assertThat(debate.judge().name()).isEqualTo("j");
        assertThat(model.config().agents()).hasSize(2);
    }

    @Test
    void mapsSequenceDescriptor() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("a1", null, null, null, false),
            new PatternDescriptor.AgentParticipant("a2", null, null, null, false));
        var descriptor = new PatternDescriptor(PatternType.SEQUENCE,
            Map.of(), participants, "seqBean");

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        assertThat(model).isInstanceOf(PatternModel.Sequence.class);
        assertThat(model.config().agents()).hasSize(2);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl annotations/runtime -Dtest=PatternDescriptorMapperTest`
Expected: Compilation error.

- [ ] **Step 3: Create PatternDescriptorMapper**

The mapper extracts typed values from the `attributes` map, separates judge participants from regular agents, and constructs the appropriate `PatternModel` variant based on `PatternType`. Agents default to `AgentModel.Worker`. Participants with `isJudge=true` are separated as the judge for Debate patterns.

- [ ] **Step 4: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl annotations/runtime -Dtest=PatternDescriptorMapperTest`
Expected: All 2 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add annotations/runtime/src/main/java/io/casehub/agency/annotations/runtime/PatternDescriptorMapper.java
git add annotations/runtime/src/test/java/io/casehub/agency/annotations/runtime/PatternDescriptorMapperTest.java
git commit -m "feat(#563): add PatternDescriptorMapper — annotations → PatternModel

Maps PatternDescriptor (flat attributes + participants) to typed
PatternModel hierarchy. Separates judge participants for Debate.

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

### Task 9: Rewrite engine adapter to delegate through PatternModel

**Files:**
- Modify: `engine-adapter-core/src/main/java/io/casehub/engine/agentic/PatternWorkerFunctionProvider.java`
- Test: `engine-adapter/src/test/java/io/casehub/engine/agentic/PatternWorkerFunctionProviderTest.java`

**Interfaces:**
- Consumes: `PatternDefinitionMapper.map()` from Task 5
- Consumes: `PatternModelCompiler.compile()` from Task 3
- Consumes: `AgentResolver` from Task 1
- Produces: Updated `PatternWorkerFunctionProvider.create()` that:
  1. Deserialises `JsonNode` → `PatternDefinition` (via Jackson)
  2. Maps → `PatternModel` (via `PatternDefinitionMapper`)
  3. Compiles → `ExecutionModel` (via `PatternModelCompiler` + engine-supplied `AgentResolver`)

- [ ] **Step 1: Write failing test for delegation**

```java
package io.casehub.engine.agentic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.casehub.agency.orchestration.execution.PatternType;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class PatternWorkerFunctionProviderTest {

    @Test
    void createsDelegatingThroughPatternModel() {
        var mapper = new ObjectMapper();
        ObjectNode node = mapper.createObjectNode();
        node.put("type", "sequence");
        var agents = node.putArray("agents");
        agents.addObject().put("name", "worker-1").put("type", "worker");
        agents.addObject().put("name", "worker-2").put("type", "worker");

        // The provider should parse this via PatternDefinition → PatternModel → ExecutionModel
        // rather than hand-rolling the parse
        var provider = new PatternWorkerFunctionProvider();
        assertThat(provider.handles(node)).isTrue();

        // Detailed assertion that the hand-rolled parser is gone
        // will be verified by checking PatternWorkerFunctionProvider
        // no longer contains buildModel() or direct JsonNode field access
    }
}
```

- [ ] **Step 2: Run test to verify current state**

Run: `mvn --batch-mode test -pl engine-adapter -Dtest=PatternWorkerFunctionProviderTest`
Expected: May pass or fail depending on current state. The key is the next step.

- [ ] **Step 3: Rewrite PatternWorkerFunctionProvider.create()**

Replace the hand-rolled `buildModel()` method and direct `JsonNode` parsing with:

1. `ObjectMapper.treeToValue(node, PatternDefinition.class)` to deserialise
2. `PatternDefinitionMapper.map(definition)` to get `PatternModel`
3. `PatternModelCompiler.compile(patternModel, engineAgentResolver)` to get `ExecutionModel`

Preserve judgment config: map `PatternJudgmentConfig` to `JudgmentModel` fields in the `PatternDefinition` before mapping.

Delete the `buildModel()` method and all direct `JsonNode` field access for pattern construction.

The engine adapter module (`engine-adapter-core`) needs a dependency on `agentic-yaml` for `PatternDefinitionMapper`. Add this to `engine-adapter-core/pom.xml`:

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-agency-agentic-yaml</artifactId>
</dependency>
```

- [ ] **Step 4: Run all engine-adapter tests**

Run: `mvn --batch-mode test -pl engine-adapter`
Expected: All tests PASS.

- [ ] **Step 5: Commit**

```bash
git add engine-adapter-core/src/main/java/io/casehub/engine/agentic/PatternWorkerFunctionProvider.java
git add engine-adapter-core/pom.xml
git add engine-adapter/src/test/java/io/casehub/engine/agentic/PatternWorkerFunctionProviderTest.java
git commit -m "feat(#563): engine adapter delegates through PatternModel

PatternWorkerFunctionProvider.create() now deserialises JsonNode →
PatternDefinition → PatternModel → ExecutionModel via the single
compilation path. Hand-rolled buildModel() parser deleted.

Fixes E3 — agents resolved via AgentResolver, no more placeholders.

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

### Task 10: Agent invocation integration test (E3 regression)

**Files:**
- Test: `agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelIntegrationTest.java`

**Interfaces:**
- Consumes: `PatternModelCompiler.compile()` from Task 3
- Consumes: `PatternModels.*` builders from Task 4
- Consumes: `OrchestratedDriver` from `io.casehub.agency.orchestration.execution`
- Consumes: `AgentResolver`, `AgentModel` from Task 1

- [ ] **Step 1: Write integration test verifying agent invocation**

```java
package io.casehub.agency.orchestration.model;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.execution.OrchestratedDriver;
import org.junit.jupiter.api.Test;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

class PatternModelIntegrationTest {

    @Test
    void compiledPatternInvokesRealAgentsNotPlaceholders() {
        var invocationCount = new AtomicInteger(0);
        AgentResolver resolver = agent -> AgentRef.external(agent.name(), ctx -> {
            invocationCount.incrementAndGet();
            return CompletableFuture.completedFuture(
                AgentResult.success("real-result-" + agent.name(), ctx));
        });

        var model = PatternModels.sequence()
            .agents(AgentModel.worker("agent-a"), AgentModel.worker("agent-b"))
            .build();

        var compiler = new PatternModelCompiler(null, null);
        var executionModel = compiler.compile(model, resolver);

        var driver = new OrchestratedDriver<>();
        var result = driver.execute(executionModel, "test-input").toCompletableFuture().join();

        assertThat(invocationCount.get()).isEqualTo(2);
        assertThat(result).isNotNull();
    }
}
```

- [ ] **Step 2: Run test to verify it passes**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelIntegrationTest`
Expected: PASS — agents are invoked with real results, not placeholders (E3 regression test).

- [ ] **Step 3: Commit**

```bash
git add agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelIntegrationTest.java
git commit -m "test(#563): integration test — compiled pattern invokes real agents

Verifies E3 regression: compiled PatternModel resolves agents via
AgentResolver and invokes them with real results, not placeholders.

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

## Batch 5: Docs + hygiene

### Task 11: Update RepositoryHygieneTest, guides, and CLAUDE.md

**Files:**
- Modify: `agency/src/test/java/io/casehub/agency/repo/RepositoryHygieneTest.java` — add `orchestration.model` package tracking
- Modify: `docs/guides/consumer-guide.md` — document PatternModel, PatternModels builders, PatternModelCompiler, AgentResolver
- Modify: `docs/guides/contributor-guide.md` — document the canonical model architecture, front-end mapping layers
- Modify: `CLAUDE.md` — add `orchestration/model/` key directory, PatternModelCompiler description, PatternModels builders

**Interfaces:**
- None — documentation only

- [ ] **Step 1: Update RepositoryHygieneTest**

Add the new `io.casehub.agency.orchestration.model` package to any tracked artifact lists. Verify the test names the new module structure correctly.

- [ ] **Step 2: Update consumer guide**

Add a section to `docs/guides/consumer-guide.md` documenting:
- `PatternModel` as the canonical declarative pattern representation
- `PatternModels.*` builders for constructing patterns programmatically
- `PatternModelCompiler` + `AgentResolver` for compiling to `ExecutionModel`
- Example: build a Debate pattern and compile it

- [ ] **Step 3: Update contributor guide**

Add a section to `docs/guides/contributor-guide.md` documenting:
- The canonical model architecture (all front ends → PatternModel → ExecutionModel)
- Front-end mapping layers (PatternDefinitionMapper, PatternDescriptorMapper)
- How to add a new pattern type (add variant to PatternModel, add to PatternModelCompiler, add builder, add mapper entries)

- [ ] **Step 4: Update CLAUDE.md**

Add key directory entry for `agency-core/src/main/java/io/casehub/agency/orchestration/model/` and update the package descriptions.

- [ ] **Step 5: Run full build**

Run: `mvn --batch-mode install`
Expected: All tests PASS, all modules compile.

- [ ] **Step 6: Commit**

```bash
git add agency/src/test/java/io/casehub/agency/repo/RepositoryHygieneTest.java
git add docs/guides/consumer-guide.md
git add docs/guides/contributor-guide.md
git add CLAUDE.md
git commit -m "docs(#563): update guides and CLAUDE.md for canonical PatternModel

Consumer guide documents PatternModel, PatternModels builders, and
PatternModelCompiler + AgentResolver API. Contributor guide documents
canonical model architecture and front-end mapping layers.

Refs casehubio/agency#563

Co-Authored-By: Claude Opus 4.6 (1M context) <noreply@anthropic.com>"
```

---

## References

- `docs/specs/issue-563-compile-yaml-to-pattern-model/2026-12-04-compile-yaml-to-pattern-model-design.md` — design spec this plan implements
- `specs/issue-563-compile-yaml-to-pattern-model/decisions.md` — 9 design decisions (D1–D9)
- `agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/PatternCompiler.java` — current broken compiler
- `agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/spec/PatternDefinition.java` — YAML spec records
- `agency-core/src/main/java/io/casehub/agency/orchestration/execution/ExecutionModel.java` — runtime model
- `agency-core/src/main/java/io/casehub/agency/orchestration/pattern/Patterns.java` — existing live builder DSL
- `engine-adapter-core/src/main/java/io/casehub/engine/agentic/PatternWorkerFunctionProvider.java` — hand-rolled parser to delete
- `annotations/runtime/src/main/java/io/casehub/agency/annotations/runtime/PatternDescriptor.java` — annotation front end
- GitHub casehubio/agency#563 — focal issue with findings E3–E19
