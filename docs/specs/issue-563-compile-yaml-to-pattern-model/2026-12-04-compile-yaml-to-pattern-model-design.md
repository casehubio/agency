# Compile YAML Front End to Canonical Pattern Model

**Issue:** casehubio/agency#563
**Date:** 2026-12-04
**Status:** Design

## Problem

Three parallel compilation paths produce `ExecutionModel`, each with different bugs and drift:

| Path | Input | Agent resolution | Status |
|------|-------|-----------------|--------|
| YAML `PatternCompiler` | `PatternDefinition` | All → placeholder `ExternalAgent` | Broken (E3–E19) |
| Engine adapter `PatternWorkerFunctionProvider` | Raw `JsonNode` | All → placeholder `ExternalAgent` | Broken, drifted |
| Java DSL `Patterns.*` builders | Programmatic API | Live `AgentRef` instances | Working |
| Annotation `PatternDescriptor` | Build-time scan | String `agentId` | Not wired |

`ExecutionModel` holds live strategy instances and lambda functions — it is an imperative runtime model, not a declarative canonical representation. Two `ExecutionModel` instances cannot be compared for equality, which blocks the acceptance criterion "YAML pattern and equivalent Java DSL pattern produce equal canonical models."

The YAML compiler parses spec fields (`Debate.judge`, `Loop.exitCondition`, `Conditional.branches`, `Htn.rootTask`, governance, swarm coordination) but ignores them at compilation. Primitives default to 0 (record defaults) instead of the builder defaults (debate `maxRounds`=5). Agents of every kind compile to no-op placeholders.

## Architecture

A new declarative `PatternModel` record hierarchy in `agency-core` becomes the canonical model that all front ends compile to:

```
YAML (PatternDefinition) ──┐
Engine adapter (JsonNode) ──┤                                          AgentResolver
Annotations (PatternDescriptor) ──┤──→ PatternModel ──→ PatternModelCompiler ──→ ExecutionModel
Java DSL (PatternModels.*) ──┘    (declarative,         (single path)           (imperative,
                                   comparable,                                   live strategies)
                                   serialisable)
```

The existing `Patterns.*` builders remain unchanged — they produce `ExecutionModel` directly with live strategies and lambdas that `PatternModel` cannot represent.

### Module placement

| Type | Module | Rationale |
|------|--------|-----------|
| `PatternModel` hierarchy | `agency-core` | Framework-neutral, no YAML/Jackson dependency |
| `PatternModelCompiler` | `agency-core` | Single compilation path, depends only on core SPIs |
| `AgentResolver` SPI | `agency-core` | Runtime-supplied, no compile-time agent binding |
| `PatternModels.*` builders | `agency-core` | Declarative builder DSL alongside existing `Patterns.*` |
| YAML → PatternModel mapping | `agentic-yaml` | Keeps Jackson/YAML concerns in the YAML module |
| Annotation → PatternModel mapping | `annotations/runtime` | Keeps annotation concerns in the annotation module |
| Engine adapter delegation | `engine-adapter-core` | Replaces hand-rolled parser with PatternModel compilation |

## PatternModel hierarchy

Sealed interface with one record variant per pattern type. Each variant wraps a `SharedPatternConfig` record carrying the 12 common fields, plus type-specific fields.

### SharedPatternConfig

```java
record SharedPatternConfig(
    @Nullable String name,
    @Nullable String description,
    @Nullable RoutingModel routing,
    @Nullable TerminationModel termination,
    @Nullable AggregationModel aggregation,
    @Nullable ActivationModel activation,
    @Nullable DecompositionModel decomposition,
    @Nullable FailurePolicy failurePolicy,
    @Nullable String task,
    List<AgentModel> agents,
    @Nullable JudgmentModel judgment,
    @Nullable GovernanceModel governance
) {
    public SharedPatternConfig {
        agents = List.copyOf(agents);
    }
}
```

### PatternModel sealed interface

```java
sealed interface PatternModel {
    PatternType patternType();
    SharedPatternConfig config();

    record Supervisor(SharedPatternConfig config) implements PatternModel {
        public PatternType patternType() { return PatternType.SUPERVISOR; }
    }

    record Debate(SharedPatternConfig config, int maxRounds,
                  @Nullable AgentModel judge) implements PatternModel {
        public PatternType patternType() { return PatternType.DEBATE; }
    }

    record Loop(SharedPatternConfig config, int maxIterations,
                @Nullable TerminationModel exitCondition) implements PatternModel {
        public PatternType patternType() { return PatternType.LOOP; }
    }

    record Parallel(SharedPatternConfig config) implements PatternModel {
        public PatternType patternType() { return PatternType.PARALLEL; }
    }

    record Voting(SharedPatternConfig config) implements PatternModel {
        public PatternType patternType() { return PatternType.VOTING; }
    }

    record Conditional(SharedPatternConfig config,
                       List<BranchModel> branches,
                       @Nullable AgentModel defaultAgent) implements PatternModel {
        public PatternType patternType() { return PatternType.CONDITIONAL; }
    }

    record Sequence(SharedPatternConfig config) implements PatternModel {
        public PatternType patternType() { return PatternType.SEQUENCE; }
    }

    record Htn(SharedPatternConfig config,
               @Nullable TaskNodeModel rootTask) implements PatternModel {
        public PatternType patternType() { return PatternType.HTN; }
    }

    record Swarm(SharedPatternConfig config,
                 @Nullable SwarmConfigModel swarmConfig) implements PatternModel {
        public PatternType patternType() { return PatternType.SWARM; }
    }
}
```

### BranchModel

```java
record BranchModel(
    String condition,
    AgentModel agent,
    @Nullable String description
) {}
```

### TaskNodeModel

```java
sealed interface TaskNodeModel {
    String name();

    record Primitive(String name, @Nullable String description,
                     @Nullable AgentModel executor) implements TaskNodeModel {}

    record Compound(String name, @Nullable String description,
                    List<TaskNodeModel> subtasks) implements TaskNodeModel {}
}
```

### SwarmConfigModel

```java
record SwarmConfigModel(
    @Nullable String coordinationModel,
    @Nullable DecisionScopeModel scope,
    @Nullable CommunicationModeModel communication,
    @Nullable TopologyModel topology,
    @Nullable InvocationPolicyModel invocationPolicy,
    @Nullable ExperienceReplayModel experienceReplay,
    double preFilterThreshold
) {}
```

## Strategy model hierarchies

Each strategy family is a sealed interface with record variants carrying configuration data. The compiler maps variant → live strategy instance.

### RoutingModel

```java
sealed interface RoutingModel {
    record Sequential() implements RoutingModel {}
    record RoundRobin() implements RoutingModel {}
    record FirstMatch(@Nullable String guard) implements RoutingModel {}
    record SelectAll() implements RoutingModel {}
    record LlmSelected(@Nullable String stateRendererRef) implements RoutingModel {}
}
```

### TerminationModel

```java
sealed interface TerminationModel {
    record MaxIterations(int max) implements TerminationModel {}
    record GoalReached(String predicate) implements TerminationModel {}
    record JudgeConvergence(@Nullable AgentModel judge, int maxIterations) implements TerminationModel {}
    record Convergence(double threshold) implements TerminationModel {}
    record Deadline(Duration timeout) implements TerminationModel {}
    record Composite(List<TerminationModel> conditions) implements TerminationModel {}
    record AllAgreed(@Nullable Set<String> resolvedStatuses) implements TerminationModel {}
    record Supervisor(String role, @Nullable String signalType) implements TerminationModel {}
    record Contested(int maxDisputeRounds) implements TerminationModel {}
    record Accepted() implements TerminationModel {}
    record TerminalOutcome() implements TerminationModel {}
}
```

### AggregationModel

```java
sealed interface AggregationModel {
    record PassThrough() implements AggregationModel {}
    record CollectAll() implements AggregationModel {}
    record MajorityVote() implements AggregationModel {}
    record Auction(@Nullable String auctionType) implements AggregationModel {}
}
```

### ActivationModel

```java
sealed interface ActivationModel {
    record OnExplicitDispatch() implements ActivationModel {}
    record MaxIterationsGuard(int maxIterations) implements ActivationModel {}
}
```

### DecompositionModel

```java
sealed interface DecompositionModel {
    record Identity() implements DecompositionModel {}
    record Static(List<DecompositionMethodModel> methods) implements DecompositionModel {}
    record Llm(int maxDepth) implements DecompositionModel {}
    record Hybrid(List<DecompositionMethodModel> staticMethods, int maxDepth,
                  @Nullable String staticFailureHint) implements DecompositionModel {}
    record CapabilityDependency() implements DecompositionModel {}
    record Heuristic(String heuristicRef) implements DecompositionModel {}
    record ForwardReasoning() implements DecompositionModel {}
    record Goap() implements DecompositionModel {}
}
```

### DecompositionMethodModel

```java
record DecompositionMethodModel(
    String name,
    @Nullable String guard,
    @Nullable Double estimatedCost,
    @Nullable Duration estimatedDuration,
    List<TaskNodeModel> tasks
) {}
```

A decomposition method defines a named set of subtasks with optional guard expression (compiled via `ExpressionEngine` at compile time), cost/duration estimates for planning heuristics, and a task tree using `TaskNodeModel` (already defined in §PatternModel hierarchy).

### TriggerModel

```java
sealed interface TriggerModel {
    record AlwaysYield() implements TriggerModel {}
    record NeverYield() implements TriggerModel {}
    record IterationBased(int every) implements TriggerModel {}
    record ConfidenceThreshold(double threshold, String extractor) implements TriggerModel {}
}
```

### CallerModel

```java
sealed interface CallerModel {
    record Single(String callerName) implements CallerModel {}
    record FanOut(List<String> callerNames, AgreementModel agreement) implements CallerModel {}
    record EscalationChain(List<String> callerNames) implements CallerModel {}
}
```

### AgreementModel

```java
sealed interface AgreementModel {
    record Unanimous() implements AgreementModel {}
    record Majority() implements AgreementModel {}
    record Threshold(int minAgreements) implements AgreementModel {}
}
```

### RetryPolicyModel

```java
record RetryPolicyModel(int maxRetries, ExhaustionPolicy exhaustionPolicy) {}
```

`ExhaustionPolicy` is an existing enum in `agency-core` (`FAIL`, `ESCALATE_NEXT_CALLER`, `TERMINATE_PATTERN`). The model reuses it directly — no model-layer wrapper needed since it carries no Jackson concerns.

### JudgmentModel

```java
record JudgmentModel(
    TriggerModel trigger,
    CallerModel caller,
    @Nullable String verifierRef,
    @Nullable AgreementModel agreement,
    @Nullable RetryPolicyModel retryPolicy
) {}
```

### OversightModel

```java
record OversightModel(
    String classifier,
    boolean reversible,
    @Nullable List<String> candidateGroups
) {}
```

### TrustRoutingModel

```java
record TrustRoutingModel(
    double threshold,
    int minimumObservations,
    double borderlineMargin,
    double blendFactor
) {}
```

### CbrRoutingModel

```java
record CbrRoutingModel(
    double successWeight,
    double gateExpiredWeight,
    double gateRejectedWeight,
    double failureWeight
) {}
```

### AttestationModel

```java
record AttestationModel(
    String observer,
    @Nullable String capabilityTag
) {}
```

### GovernanceModel

```java
record GovernanceModel(
    @Nullable OversightModel oversight,
    @Nullable TrustRoutingModel trustRouting,
    @Nullable CbrRoutingModel cbrRouting,
    @Nullable AttestationModel attestation
) {}
```

### TopologyModel

```java
sealed interface TopologyModel {
    record Swarm(@Nullable String authority) implements TopologyModel {}

    record Hive(@Nullable String authority, @Nullable List<String> roles,
                @Nullable String orchestration,
                @Nullable Map<String, RolePolicyModel> policy) implements TopologyModel {}

    record Mesh(@Nullable String authority) implements TopologyModel {}

    record Many() implements TopologyModel {}

    record MultiSwarm(@Nullable String authority,
                      Map<String, TopologyModel> swarms,
                      @Nullable MultiSwarmCoordinationModel coordination) implements TopologyModel {}

    record Distributed(@Nullable String authority,
                       @Nullable Map<String, SwarmAgentModel> agents,
                       @Nullable Double convergenceThreshold,
                       @Nullable BudgetModel budget) implements TopologyModel {}
}
```

### TopologyModel supporting records

```java
record RolePolicyModel(
    @Nullable List<String> obligations,
    @Nullable List<String> permissions,
    @Nullable Integer minAgents,
    @Nullable Integer maxAgents,
    @Nullable String vocabulary,
    @Nullable List<String> incompatibleWith
) {}

record MultiSwarmCoordinationModel(
    @Nullable Double relevanceThreshold,
    @Nullable Double escalationThreshold,
    @Nullable Double convergenceThreshold
) {}

record SwarmAgentModel(String role, @Nullable List<String> capabilities,
                       @Nullable String model) {}

record BudgetModel(@Nullable Integer maxTokensPerTick,
                   @Nullable Integer maxConcurrentCalls) {}
```

### InvocationPolicyModel

```java
record InvocationPolicyModel(
    int maxCalls,
    long maxTokens,
    double reserveFraction,
    int maxCallsPerAgent,
    long maxTokensPerAgent
) {}
```

### DecisionScopeModel

```java
sealed interface DecisionScopeModel {
    record Reactive() implements DecisionScopeModel {}
    record TaskAdaptation() implements DecisionScopeModel {}
    record FullAutonomy() implements DecisionScopeModel {}
}
```

### CommunicationModeModel

```java
sealed interface CommunicationModeModel {
    record Stigmergy() implements CommunicationModeModel {}
    record DirectMessaging() implements CommunicationModeModel {}
    record Broadcast() implements CommunicationModeModel {}
    record GroupChannel() implements CommunicationModeModel {}
}
```

### ExperienceReplayModel

```java
record ExperienceReplayModel(int maxTraces, double minSimilarity) {}
```

## AgentModel hierarchy

Sealed interface with 5 variants matching `AgentRefSpec`. Each variant carries the data needed for late-bound resolution.

```java
sealed interface AgentModel {
    String name();
    @Nullable String description();
    @Nullable List<String> capabilities();
    @Nullable String model();

    record Worker(String name, @Nullable String description,
                  @Nullable List<String> capabilities,
                  @Nullable String model) implements AgentModel {}

    record Channel(String name, @Nullable String description,
                   @Nullable List<String> capabilities,
                   @Nullable String model,
                   String channelId) implements AgentModel {}

    record Human(String name, @Nullable String description,
                 @Nullable List<String> capabilities,
                 @Nullable String model) implements AgentModel {}

    record External(String name, @Nullable String description,
                    @Nullable List<String> capabilities,
                    @Nullable String model) implements AgentModel {}

    record Composed(String name, @Nullable String description,
                    @Nullable List<String> capabilities,
                    @Nullable String model,
                    PatternModel pattern) implements AgentModel {}
}
```

## AgentResolver SPI

Late-bound resolution from string agent names to live `AgentRef` instances.

```java
@FunctionalInterface
interface AgentResolver {
    AgentRef resolve(AgentModel agent);
}
```

The engine adapter supplies a resolver that maps names to `Worker` instances via `WorkerRuntime`. Test harnesses supply mock resolvers. `Composed` agents are resolved recursively — the resolver compiles the nested `PatternModel` and wraps the result in `AgentRef.ComposedAgent`.

## PatternModelCompiler

Single compilation path: `PatternModel` + `AgentResolver` → `ExecutionModel`.

```java
class PatternModelCompiler {

    private final ExpressionEngine expressionEngine;
    private final AgentProvider agentProvider;

    PatternModelCompiler(ExpressionEngine expressionEngine, AgentProvider agentProvider) {
        this.expressionEngine = expressionEngine;
        this.agentProvider = agentProvider;
    }

    ExecutionModel<?> compile(PatternModel model, AgentResolver resolver) {
        // 1. Resolve agents via resolver → List<RoutingCandidate>
        // 2. Apply pattern-type defaults where config fields are null
        // 3. Instantiate strategy objects from sealed config records
        //    - ExpressionEngine compiles guard predicates (FirstMatch.guard)
        //      and goal predicates (GoalReached.predicate)
        //    - AgentProvider supplies LLM access for LlmSelectedRouting
        // 4. Construct ExecutionModel with all fields populated
    }
}
```

### Default strategy table

When a strategy field is null in `SharedPatternConfig`, the compiler applies pattern-type defaults:

| Pattern | Default routing | Default termination | Default aggregation | Default activation | Default decomposition |
|---------|----------------|--------------------|--------------------|-------------------|-----------------------|
| Sequence | Sequential | MaxIterations(agents.size) | PassThrough | OnExplicitDispatch | Identity |
| Parallel | SelectAll | MaxIterations(1) | CollectAll | OnExplicitDispatch | Identity |
| Loop | RoundRobin | MaxIterations(maxIterations) | PassThrough | OnExplicitDispatch | Identity |
| Conditional | (branch-evaluating) | MaxIterations(1) | PassThrough | OnExplicitDispatch | Identity |
| Supervisor | FirstMatch | MaxIterations(10) | PassThrough | OnExplicitDispatch | Identity |
| Debate | RoundRobin | MaxIterations(maxRounds) | CollectAll | OnExplicitDispatch | Identity |
| Voting | SelectAll | MaxIterations(1) | MajorityVote | OnExplicitDispatch | Identity |
| Htn | Sequential | MaxIterations(1) | PassThrough | OnExplicitDispatch | Identity |
| Swarm | (SwarmRoutingStrategy) | MaxIterations(20) | PassThrough | OnExplicitDispatch | Identity |

### Pattern-specific defaults

| Field | Default | Source |
|-------|---------|--------|
| `Debate.maxRounds` | 5 | Java DSL `DebateBuilder` default |
| `Loop.maxIterations` | 10 | Sensible default; 0 is never correct |
| `Conditional.branches` | empty list | Validation rejects empty |
| `Htn.rootTask` | null | Validation rejects null |
| `Deadline.timeout` | — | `TerminationModel.Deadline` carries a `Duration`. The compiler creates the `Instant` anchor at execution time (`Instant.now().plus(duration)` inside the driver's `execute()` call), not at compile time (fixes E17) |

### ExecutionModel field population

`ExecutionModel` has fields beyond the strategy objects. The compiler populates them as follows:

| Field | Source |
|-------|--------|
| `candidateSupplier` | Wraps the resolved `List<RoutingCandidate>` in a `Supplier`: `() -> resolvedCandidates` |
| `backend` | Always `null`. Backend selection is a runtime concern — the caller sets the backend post-compilation via the engine adapter or driver |
| `listeners` | Always `List.of()`. Event listeners are registered at runtime by the execution driver, not declared in the pattern model |
| `task` | From `SharedPatternConfig.task`, defaulting to `"execution"` if null |
| `patternType` | Derived from the `PatternModel` variant via `patternType()` |

### Loop exitCondition composition

When `PatternModel.Loop` has both an `exitCondition` (a `TerminationModel`, typically `GoalReached`) and a `SharedPatternConfig.termination`, the compiler composes them with OR semantics — the loop exits when either condition is satisfied. If only `exitCondition` is set, the compiler composes it with the default `MaxIterations(maxIterations)`. The `PatternDefinitionMapper` converts the YAML string `exitCondition` to `TerminationModel.GoalReached(predicate)`.

### Conditional branch compilation

When `PatternModel.Conditional` has branches, the compiler replaces the default `FirstMatch` routing with a branch-evaluating routing strategy:

1. Compile each `BranchModel.condition` string via `ExpressionEngine` → `Predicate<T>`
2. Resolve each `BranchModel.agent` via `AgentResolver` → `AgentRef`
3. If `defaultAgent` is set, resolve it via `AgentResolver` as the fallback
4. Construct a routing strategy that evaluates branches in declaration order, returning the first match's resolved agent — or the default if no branch matches, or `Unresolvable` if no default and no match
5. Add all branch agents and the default agent to the candidate list (not just `SharedPatternConfig.agents`)

This matches the existing `ConditionalBuilder.build()` behaviour, where branches are `Predicate<T>` lambdas and the builder constructs an inline routing strategy. The difference is that the compiler takes string conditions and compiles them via `ExpressionEngine`, while the DSL takes lambdas directly.

The default routing entry in the strategy table shows `(branch-evaluating)` for Conditional — this is a compiler-constructed routing strategy, not a named `RoutingModel` variant.

### Convergence termination

`TerminationModel.Convergence(threshold)` carries only a threshold. The existing `TerminationConditionRegistry` throws `UnsupportedOperationException` because convergence requires state extraction functions that cannot be expressed declaratively. The compiler throws the same error — convergence termination is only available through the Java DSL (`Patterns.*`) where the caller supplies the extraction function as a lambda.

### Judgment caller resolution (E7 fix)

`CallerModel` carries string names (`Single(callerName)`, `FanOut(callerNames)`, `EscalationChain(callerNames)`). The compiler resolves each name to a live `AgentRef` via `AgentResolver`:

1. Create `AgentModel.Worker(callerName, null, null, null)` from the string name
2. Pass to `AgentResolver.resolve()` → `AgentRef`
3. Construct `CallerRef.agent(callerName, agentRef)` with a non-null `agentRef`

This fixes E7: the existing `CallerStrategyRegistry` creates `CallerRef.agent(name, null)` — the null `agentRef` causes NPEs downstream. The compiler guarantees a resolved, non-null `AgentRef` for every caller.

Judgment callers in the YAML schema carry only string names, so `CallerModel` resolves them as Workers (the default agent type). If a caller name does not resolve, `AgentResolver` throws and the error surfaces at compile time — not at runtime as a null dereference.

### JudgeConvergence compilation

`TerminationModel.JudgeConvergence(@Nullable AgentModel judge, int maxIterations)` carries the judge agent and safety cap. The compiler resolves these as follows:

- **judge:** If non-null, resolved via `AgentResolver` → `AgentRef`. If null and the pattern is `Debate`, the compiler takes `Debate.judge` as the judge agent. The validator rejects null judge on non-Debate patterns.
- **maxIterations:** Used directly as the runtime `JudgeConvergence` safety cap.
- **agentCount:** Derived at compile time from `SharedPatternConfig.agents.size()` — not stored in the model.
- **invoker:** Constructed by the compiler from the resolved judge `AgentRef`.
- **convergencePredicate:** Defaults to `result.status() == SUCCESS` (matching the runtime convenience constructor).

The mapper converts `TerminationSpec.JudgeConvergence(AgentRefSpec judge, int maxIterations)` → `TerminationModel.JudgeConvergence(AgentModel.from(judge), maxIterations)`.

## PatternModelValidator

Optional pre-execution validation. Catches errors that would otherwise surface at execution time.

```java
class PatternModelValidator {

    List<ValidationError> validate(PatternModel model) {
        // Structural validation (no AgentResolver needed):
        // - Required fields present (agents non-empty, etc.)
        // - Pattern-specific invariants (Conditional has branches, Htn has rootTask)
        // - Termination parameters positive (maxIterations > 0, maxRounds > 0)
        // - No circular Composed agent references
    }

    List<ValidationError> validate(PatternModel model, AgentResolver resolver) {
        // Structural validation + agent resolution validation:
        // - All agent names resolvable
        // - Agent kind matches resolver result (Worker name resolves to Worker, etc.)
    }
}
```

Validation errors are descriptive messages naming the field — never NPE or ClassCastException (fixes E19).

## Front-end mapping layers

### YAML → PatternModel (in agentic-yaml)

`PatternDefinitionMapper` replaces the compilation logic currently in `PatternCompiler`. It maps `PatternDefinition` → `PatternModel`:

- Each `PatternDefinition` variant maps to the corresponding `PatternModel` variant
- `AgentRefSpec` variants map to `AgentModel` variants
- `RoutingSpec`/`TerminationSpec`/etc. map to `RoutingModel`/`TerminationModel`/etc.
- Jackson-specific concerns (kebab-case aliases, `@JsonSubTypes`) stay in `PatternDefinition`
- `PatternCompiler.compile()` changes signature: returns `PatternModel` instead of `ExecutionModel`

### Annotations → PatternModel (in annotations/runtime)

`PatternDescriptorMapper` maps the flat `PatternDescriptor` (PatternType + Map<String, Object> attributes + List<AgentParticipant>) into the typed `PatternModel` hierarchy:

- `PatternType` determines the `PatternModel` variant
- Attributes are type-checked and extracted into the variant's fields
- `AgentParticipant` maps to `AgentModel.Worker` (default) or the variant matching its declared type

### Engine adapter → PatternModel (in engine-adapter-core)

`PatternWorkerFunctionProvider.create()` changes from hand-rolled `JsonNode` parsing to:

1. Deserialise `JsonNode` → `PatternDefinition` (via Jackson)
2. Map `PatternDefinition` → `PatternModel` (via `PatternDefinitionMapper`)
3. Compile `PatternModel` → `ExecutionModel` (via `PatternModelCompiler` + engine-supplied `AgentResolver`)

The hand-rolled parser is deleted. Judgment config parsing is preserved — it maps to `JudgmentModel` in the `PatternModel`.

### Java DSL → PatternModel (new PatternModels.* builders in agency-core)

New builder DSL that produces `PatternModel`:

```java
PatternModel model = PatternModels.debate()
    .agents(AgentModel.worker("analyst"), AgentModel.worker("critic"))
    .judge(AgentModel.worker("judge"))
    .maxRounds(5)
    .termination(new TerminationModel.Convergence(0.9))
    .build();
```

Existing `Patterns.*` builders are unchanged — they produce `ExecutionModel` directly with live strategies.

## Schema fixes (E12)

The JSON schema generator (`AgencySchemaGenerator`) produces camelCase discriminators where Jackson expects kebab-case. The fix:

1. Align discriminator values with Jackson's `@JsonSubTypes` name attributes (kebab-case)
2. Remove `unevaluatedProperties: false` or add aliases for kebab variants
3. `SchemaDriftTest` validates against Jackson round-trip (not just generator-to-baseline)

This is a schema-generation fix, not a `PatternModel` concern — `PatternModel` has no Jackson annotations.

## Findings resolution

| Finding | Fix | Where |
|---------|-----|-------|
| E3 (placeholder agents) | `AgentResolver` SPI replaces placeholder lambdas | `PatternModelCompiler` |
| E4 (string termination result) | Compiler uses proper termination with `AggregationModel` result | `PatternModelCompiler` |
| E7 (null agentRef NPE in CallerRef) | `JudgmentModel.caller` validated; compiler resolves to real `CallerRef` | `PatternModelCompiler` + `PatternModelValidator` |
| E11 (parsed but ignored fields) | All fields map to `PatternModel`; compiler wires them or governance carries them | `PatternDefinitionMapper` + `PatternModelCompiler` |
| E12 (schema kebab vs camelCase) | Schema generator aligned with Jackson | `AgencySchemaGenerator` |
| E17 (deadline at compile time) | `Deadline` carries `Duration`; anchored at execution time in compiler | `TerminationModel.Deadline` + `PatternModelCompiler` |
| E18 (0 defaults for primitives) | `Debate.maxRounds` defaults to 5, `Loop.maxIterations` to 10 | `PatternModelCompiler` default table |
| E19 (NPE instead of validation error) | `PatternModelValidator` with descriptive errors | `PatternModelValidator` |

## Testing strategy

### Equality tests (per pattern type)

For each of the 9 pattern types, construct the pattern via YAML and via `PatternModels.*` builder. Assert the resulting `PatternModel` instances are equal:

```java
@ParameterizedTest
@MethodSource("patternTypes")
void yamlAndDslProduceEqualModels(String yamlFile, Supplier<PatternModel> dslBuilder) {
    var definition = yamlMapper.readValue(load(yamlFile), PatternDefinition.class);
    PatternModel fromYaml = PatternDefinitionMapper.map(definition);
    PatternModel fromDsl = dslBuilder.get();
    assertEquals(fromYaml, fromDsl);
}
```

### Agent invocation tests

Compile a YAML pattern with a test `AgentResolver` that maps names to mock agents. Execute the pattern and assert each declared agent was invoked with the expected input and returned its real result.

### Validation tests

For each finding (E7, E19), write a test that feeds invalid YAML and asserts a descriptive `ValidationError` — not an NPE or ClassCastException.

### Schema round-trip tests

Parse example YAML files with Jackson, serialise back to YAML, re-parse, and assert equality. Validate against the generated JSON schema.

### Regression tests per finding

Each finding gets a test that fails before the fix and passes after. Findings marked P (plausible) are reproduced by a test before any fix is written.

## Migration

1. `PatternModel` hierarchy, `PatternModelCompiler`, `PatternModelValidator`, `AgentResolver`, `PatternModels.*` builders created in `agency-core`
2. `PatternDefinitionMapper` created in `agentic-yaml` — `PatternCompiler.compile()` returns `PatternModel`
3. `PatternDescriptorMapper` created in `annotations/runtime`
4. `PatternWorkerFunctionProvider` rewritten to delegate through `PatternModel`
5. Hand-rolled `JsonNode` parser in `PatternWorkerFunctionProvider.create()` deleted
6. Schema generator fixed for kebab-case discriminators
7. `RepositoryHygieneTest` updated for new module structure
8. Consumer guide and contributor guide updated

## References

- `agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/PatternCompiler.java` — current YAML compiler (broken)
- `agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/spec/PatternDefinition.java` — YAML spec records
- `agency-core/src/main/java/io/casehub/agency/core/orchestration/execution/ExecutionModel.java` — runtime model
- `agency-core/src/main/java/io/casehub/agency/core/orchestration/execution/PatternType.java` — pattern type enum
- `agency-core/src/main/java/io/casehub/agency/core/AgentRef.java` — runtime agent ref variants
- `agency-core/src/main/java/io/casehub/agency/core/orchestration/pattern/Patterns.java` — Java DSL entry point
- `engine-adapter-core/src/main/java/io/casehub/engine/agentic/PatternWorkerFunctionProvider.java` — hand-rolled parser
- `annotations/runtime/src/main/java/io/casehub/agency/annotations/runtime/PatternDescriptor.java` — annotation front end
- `agentic-yaml/src/main/java/io/casehub/agency/agentic/yaml/schema/AgencySchemaGenerator.java` — schema generator
- Issue casehubio/agency#563 — findings E3, E4, E7, E11, E12, E17, E18, E19
