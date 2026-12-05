# Activate the Quarkus Extensions, Annotation Front End and CDI/Spring Wiring

**Issue:** casehubio/agency#564
**Branch:** issue-564-activate-quarkus-ext
**Date:** 2026-12-05

---

## Problem Statement

An audit of agency's extension infrastructure (epic #556) found that
none of the four Quarkus deployment modules are discoverable as
extensions, the annotation build steps are dead code, and the
hand-mirrored CDI and Spring wiring classes have diverged without
any guard. Nine findings across three areas:

**Deployment modules (E5, E22, E23):**

- No `quarkus-extension.properties` anywhere — none of the 4 deployment
  modules (annotations, agentic-yaml, summarisation-yaml, speech) are
  activated as Quarkus extensions.
- `agentic-yaml-deployment` excludes a phantom file
  (`AvatarSpeechProcessor.java`); the actual JDK 22 reference is
  `AvatarRecorder` on line 240 of `AgenticYamlProcessor`.
- YAML discovery only handles `file:` URLs; patterns in dependency
  JARs are silently skipped. `.yml` extension fallback is inconsistent.
- `SummarisationYamlProcessor.discoverPipelines()` always returns
  an empty list — it is a stub.

**Annotation front end (E5, E24):**

- `AgencyAnnotationsProcessor` only has `feature()`. The 3 step classes
  (`PatternAnnotationStep`, `GovernanceAnnotationStep`,
  `CustomizeAnnotationStep`) are fully implemented but never called.
- The annotation recorder has 4 bugs:
  1. Judge also debates — `buildDebate` includes the judge in the
     debaters array (line 66-67).
  2. Failed futures — every `AgentRef` wired to
     `CompletableFuture.failedFuture()` (line 151-154).
  3. Strategy attributes ignored — `@Supervisor(routing=...)`,
     `@Voting(strategy=...)`, `@Htn(decomposition=...)` values
     extracted but never read.
  4. Empty default names — `@Agent` without explicit `name` produces
     label `""`, causing collisions.

**CDI/Spring wiring (E6, E13, E14, E15, E16):**

- `AgenticRecorder` passes `null` AgentProvider to topology compilers →
  guaranteed NPE at `Objects.requireNonNull` in `HivePatternAdapter`
  (E6).
- Duplicate `NarrativeMemory` producers in `AgencyBeans` — lines 151
  and 181 produce identical `@DefaultBean` instances (E15).
- Spring `@ConditionalOnMissingBean` keyed on concrete default return
  types — user override causes `NoUniqueBeanDefinitionException` (E13).
- `TestApplication` excludes `AgencyAutoConfiguration` — zero real
  Spring coverage (E14).
- `nullableFrom`/`optionalFrom` treats ambiguous CDI resolution as
  absent — silently disables both beans (E16).
- 7 `@ApplicationScoped` agency-core classes have no Spring counterpart.
- Major `CognitionAvatarAdapter` divergence: CDI uses
  `CognitionCoreFactory` with ~10 params; Spring uses
  `CognitivePipelineBuilder` with ~30.
- No drift guard between the two wiring classes.

---

## Architecture

### Design Principle: One Path, One Truth

Every front end (YAML, annotations, Java DSL) targets the canonical
`PatternModel` from #563. `PatternModelCompiler` is the single
compilation path to `ExecutionModel`. No front end constructs
`ExecutionModel` directly.

```
                  PatternDefinition (YAML)
                         │
                  PatternDefinitionMapper
                         │
  @Supervisor, @Debate   │   PatternModels (DSL)
         │               │          │
  PatternDescriptor      │          │
         │               │          │
  PatternDescriptorMapper│          │
         │               │          │
         └───────────────┼──────────┘
                         │
                    PatternModel
                   (+ GovernanceModel)
                         │
                  PatternModelCompiler
                    + AgentResolver
                         │
                   ExecutionModel

  @OversightGate, @TrustRouted, @CbrRouted, @Attestation
         │
  GovernanceDescriptor
         │
  GovernanceDescriptorMapper ──→ GovernanceModel ──→ SharedPatternConfig.governance
```

### CDI/Spring Parity Architecture

```
                  agency-core
              ┌──────────────────┐
              │  Shared Builder  │  ← framework-neutral wiring logic
              │  (CognitionAvatarAdapterBuilder, etc.)
              └──────────────────┘
                 ↑              ↑
        AgencyBeans      AgencyAutoConfiguration
         (CDI)                (Spring)
                 ↓              ↓
           Drift Guard Test
     (RepositoryHygieneTest asserts
      same bean types produced)
```

Both wiring classes call the same shared builder for complex beans
(starting with `CognitionAvatarAdapter`). The drift guard catches
missing/extra bean types. The shared builder prevents internal wiring
divergence.

---

## Deployment Module Changes

### quarkus-extension.properties

Each deployment module needs a corresponding `quarkus-extension.properties`
in the **runtime** module's `src/main/resources/META-INF/`. This follows
the standard Quarkus extension pattern used by the engine repo.

| Deployment Module | Runtime Module | Properties Content |
|---|---|---|
| `annotations/deployment` | `annotations/runtime` | `deployment-artifact=io.casehub:casehub-agency-annotations-deployment` |
| `agentic-yaml-deployment` | `agentic-yaml` | `deployment-artifact=io.casehub:casehub-agency-agentic-yaml-deployment` |
| `summarisation-yaml-deployment` | `summarisation-yaml` | `deployment-artifact=io.casehub:casehub-agency-summarisation-yaml-deployment` |
| `speech-deployment` | `speech-ws` | `deployment-artifact=io.casehub:casehub-agency-speech-deployment` |

### FeatureBuildItems

Each processor needs a `feature()` `@BuildStep` returning a
`FeatureBuildItem` so the extension name appears in the Quarkus
startup banner. `AgencyAnnotationsProcessor` and
`SummarisationYamlProcessor` already have this;
`AgenticYamlProcessor` and `SpeechAvatarProcessor` need it.

### agentic-yaml-deployment Fixes

1. **JDK 22 exclusion (E22):** The pom.xml `<exclude>` names
   `AvatarSpeechProcessor.java` which doesn't exist. The actual
   JDK 22 reference is the `registerAvatarConfig` build step (line
   237-252) which uses `AvatarRecorder`. Fix: extract the avatar
   config build step into a separate processor class
   (`AvatarConfigProcessor.java`) and exclude **that** file below
   JDK 22.

2. **file: URL only (E23):** `discoverAndValidatePatterns()` only
   processes `file:` protocol URLs. Fix: add `jar:` URL handling
   using `JarURLConnection` or the Quarkus `ClassPathUtils` API.
   This enables patterns from dependency JARs.

3. **.yml inconsistency (E23):** Two config discovery methods lack
   `.yml` fallback and need the fix:
   - `discoverWorldConfig()` — only checks `META-INF/world.yaml`
   - `discoverCognitionConfig()` — only checks `META-INF/cognition.yaml`

   The other three methods already handle both extensions:
   `discoverAndValidatePatterns()` (filter), `discoverPromptOptimisationConfig()`
   (fallback), `discoverAvatarConfig()` (fallback).

4. **Package mismatch (module-wide):** The entire `agentic-yaml` module
   has a systematic package mismatch — all classes declare
   `package io.casehub.agency.core.yaml.*` but live under
   `io/casehub/agency/agentic/yaml/*/` on disk. Affected classes:

   | File | Declared Package | Disk Path |
   |---|---|---|
   | `AgenticYamlProcessor` | `io.casehub.agency.core.yaml.deployment` | `io/casehub/agency/agentic/yaml/deployment/` |
   | `AgenticRecorder` | `io.casehub.agency.core.yaml.runtime` | `io/casehub/agency/agentic/yaml/runtime/` |
   | `AgencySpecsBean` | `io.casehub.agency.core.yaml.runtime` | `io/casehub/agency/agentic/yaml/runtime/` |
   | `AgencySpecsResource` | `io.casehub.agency.core.yaml.runtime` | `io/casehub/agency/agentic/yaml/runtime/` |
   | `AvatarRecorder` | `io.casehub.agency.core.yaml.runtime` | `io/casehub/agency/agentic/yaml/runtime/` |
   | `AvatarConfigBean` | `io.casehub.agency.core.yaml.runtime` | `io/casehub/agency/agentic/yaml/runtime/` |
   | `AvatarConfigResource` | `io.casehub.agency.core.yaml.runtime` | `io/casehub/agency/agentic/yaml/runtime/` |

   Fix: align all package declarations to match the directory structure
   (`io.casehub.agency.agentic.yaml.deployment` /
   `io.casehub.agency.agentic.yaml.runtime`). Update all import
   references across the codebase.

### summarisation-yaml-deployment Fixes

`SummarisationYamlProcessor.discoverPipelines()` is a static method
that always returns an empty list. Fix: convert to a `@BuildStep`
that discovers and parses YAML files from
`META-INF/summarisation/`, validates them against a
`SummariserRegistry`, and produces a build item. Follow the same
pattern as `AgenticYamlProcessor.discoverAndValidatePatterns()` but
with `jar:` URL support from the start.

### AgenticRecorder Null AgentProvider (E6)

The recorder passes `null` to `HiveTopologyCompiler.compile(spec, null)`
and `DistributedTopologyCompiler.compile(spec, null)`. Both downstream
compilers hit `Objects.requireNonNull(agentProvider)` → NPE.

Fix: the build steps that call `compileHiveTopology()` and
`compileDistributedTopology()` must add `BeanContainerBuildItem`
to their parameters and extract `AgentProvider` from the CDI
container at runtime:

```java
@BuildStep
@Record(RUNTIME_INIT)
List<SyntheticBeanBuildItem> registerHiveTopologies(
        AgenticRecorder recorder,
        TopologyBuildItem topologies,
        BeanContainerBuildItem beanContainer) {
    // AgentProvider is extracted at runtime via the container
    return topologies.hiveTopologies().stream()
            .map(spec -> {
                RuntimeValue<HiveTopologyCompiler.CompiledHive> rv =
                        recorder.compileHiveTopology(spec, beanContainer.getValue());
                ...
            })
            .toList();
}
```

The recorder method signature changes to accept `BeanContainer`:
```java
public RuntimeValue<CompiledHive> compileHiveTopology(
        TopologySpec.Hive spec, BeanContainer beanContainer) {
    AgentProvider agentProvider = beanContainer.beanInstance(AgentProvider.class);
    return new RuntimeValue<>(new HiveTopologyCompiler().compile(spec, agentProvider));
}
```

Same pattern for `compileDistributedTopology()`. The `AgentProvider`
is `@ApplicationScoped` and provided by platform-agent-api.

---

## Annotation Front End

### Processor Wiring

Wire the 3 existing step classes into the build via new `@BuildStep`
methods in `AgencyAnnotationsProcessor`:

1. **Pattern + governance scan step:** Consume
   `CombinedIndexBuildItem`, invoke `PatternAnnotationStep.scan(index)`
   which now also extracts governance annotations per pattern method,
   produce `PatternDescriptorBuildItem` carrying the list of
   `PatternDescriptor` (each with its own `@Nullable GovernanceModel`).

   **Why governance is merged into the pattern scan:** The previous
   design had a separate `GovernanceDescriptorBuildItem` and required
   the record step to "correlate" governance entries with their owning
   pattern. This correlation is structurally impossible —
   `GovernanceDescriptor` has no method identity
   (`governanceType()` and `config()` only), so a flat
   `List<GovernanceDescriptor>` cannot be matched to patterns.

   The fix merges governance extraction into `PatternAnnotationStep`:
   - `PatternAnnotationStep.scan()` already iterates over pattern
     methods via `collectPatternMethods()`. For each method, it now
     also checks for governance annotations (`@OversightGate`,
     `@TrustRouted`, `@CbrRouted`, `@Attestation`) and extracts them
     into a merged `GovernanceModel`
   - Governance extraction logic is factored into static helpers on
     `GovernanceAnnotationStep` (e.g.,
     `GovernanceAnnotationStep.extractGovernanceForMethod(MethodInfo)`)
     so the extraction code is not duplicated
   - Multiple governance annotations on the same method (e.g.,
     `@OversightGate` + `@TrustRouted`) are merged into a single
     `GovernanceModel` with the corresponding fields populated
   - `PatternDescriptor` is extended with a governance field (see
     below)
   - `GovernanceAnnotationStep.scan()` remains for standalone
     validation of `@Worker`+governance combinations (which are not
     patterns and are handled by the engine annotation processor)

   **`PatternDescriptor` extension:**
   ```java
   public record PatternDescriptor(
       PatternType patternType,
       Map<String, Object> attributes,
       List<AgentParticipant> participants,
       String beanName,
       @Nullable GovernanceModel governance  // ← new field
   ) { ... }
   ```

   `GovernanceModel` and its sub-records (`OversightModel`,
   `TrustRoutingModel`, `CbrRoutingModel`, `AttestationModel`) are
   all records of simple types (String, double, int, boolean,
   List\<String\>) — fully Quarkus-recordable as bytecode.

2. **Governance validation step:** Consume `CombinedIndexBuildItem`,
   invoke `GovernanceAnnotationStep.scan(index)` for validation only
   — ensures every `@OversightGate`, `@TrustRouted`, etc. sits on a
   method with `@Worker` or a pattern annotation. No build item
   produced (validation-only step).

3. **Customize scan step:** Consume `CombinedIndexBuildItem`, invoke
   `CustomizeAnnotationStep.scan(index)`, produce
   `CustomizeBuildItem`.

4. **Record step:** `@Record(RUNTIME_INIT)` — take
   `PatternDescriptorBuildItem`, a `BeanContainerBuildItem`, and a
   recorder. For each `PatternDescriptor`, pass it directly to the
   recorder. `PatternDescriptor` now carries its own governance, so
   no cross-build-item correlation is needed. The recorder calls
   `PatternDescriptorMapper.map()` → `PatternModelCompiler.compile()`
   at runtime with CDI-resolved `AgentProvider`.

5. **@Customize deferred:** `CustomizeBuildItem` is produced by the
   scan step for validation purposes (ensuring `@Customize` methods
   reference valid builder types and patterns). However, the new
   compilation path (PatternModel → PatternModelCompiler) bypasses
   the builder API that `@Customize` hooks into. Runtime application
   of `@Customize` callbacks in the new flow requires a new
   customization hook point on `PatternModelCompiler` or
   `ExecutionModel`. This is deferred to a follow-up issue
   (casehubio/agency#TBD — file at implementation time).

### Recorder Replacement

Delete the recorder's direct `ExecutionModel` construction methods
(`buildSupervisor`, `buildDebate`, `buildVoting`, etc.). Replace
with:

```java
@Recorder
public class AgencyAnnotationsRecorder {
    public RuntimeValue<ExecutionModel<?>> compilePattern(
            PatternDescriptor descriptor,
            BeanContainer beanContainer) {
        AgentProvider agentProvider = beanContainer.beanInstance(AgentProvider.class);
        PatternModel model = PatternDescriptorMapper.map(descriptor);
        AgentResolver resolver = agent -> AgentRef.external(agent.name(),
                ctx -> agentProvider.invoke(...));
        return new RuntimeValue<>(
                new PatternModelCompiler(agentProvider).compile(model, resolver));
    }
}
```

Note: `PatternDescriptor` is passed directly (not serialised to
JSON) — Quarkus records it as bytecode since it is a record of
simple types (including `@Nullable GovernanceModel` which contains
only recordable sub-records). `PatternModelCompiler` is instantiated
(not called statically) because it requires `AgentProvider` at
construction. `AgentResolver.resolve()` takes `AgentModel` (not a
name string). Governance is carried inside `PatternDescriptor` —
no separate parameter needed.

### Strategy Attribute Mapping (E24.3)

The annotation `PatternDescriptorMapper.map()` currently passes
`null` for routing, aggregation, activation, and decomposition in
`SharedPatternConfig`. This means strategy attributes declared on
annotations are extracted by `PatternAnnotationStep` but silently
dropped by the mapper.

The annotations declare strategy attributes as `Class` references:
- `@Supervisor(routing = RoundRobinRouting.class)` → `Class<? extends RoutingStrategy>`
- `@Supervisor(aggregation = CollectAll.class)` → `Class<? extends AggregationStrategy>`
- `@Supervisor(decomposition = ...)` → `Class<? extends DecompositionStrategy>`
- `@Voting(strategy = MajorityVote.class)` → `Class<? extends AggregationStrategy>`
- `@Htn(decomposition = StaticDecomposition.class)` → `Class<? extends DecompositionStrategy>`

`PatternAnnotationStep.extractAttributes()` stores these as class
name strings (via Jandex `value.asClass().name().toString()`). Only
explicitly set attributes appear — Jandex does not emit defaults.

Fix: update `PatternDescriptorMapper.map()` to read strategy
attributes from `descriptor.attributes()` and governance from
`descriptor.governance()`:

```java
public static PatternModel map(PatternDescriptor descriptor) {
    var allAgents = descriptor.participants().stream()
        .filter(p -> !p.isJudge())
        .map(PatternDescriptorMapper::toAgentModel)
        .toList();

    var config = new SharedPatternConfig(
        null, null,
        mapRouting(descriptor.attributes()),
        null,
        mapAggregation(descriptor.attributes()),
        null,
        mapDecomposition(descriptor.attributes()),
        null, null,
        allAgents, null, descriptor.governance());

    // pattern-type-specific construction (unchanged)
    return switch (descriptor.patternType()) { ... };
}
```

The strategy mappers convert class name strings to model subtypes:

```java
private static @Nullable RoutingModel mapRouting(Map<String, Object> attrs) {
    var className = (String) attrs.get("routing");
    if (className == null) return null;  // use pattern-type default
    return switch (className) {
        case String s when s.endsWith("SequentialRouting") -> new RoutingModel.Sequential();
        case String s when s.endsWith("RoundRobinRouting") -> new RoutingModel.RoundRobin();
        case String s when s.endsWith("FirstMatchRouting") -> new RoutingModel.FirstMatch(null);
        case String s when s.endsWith("SelectAllRouting") -> new RoutingModel.SelectAll();
        case String s when s.endsWith("LlmSelectedRouting") -> new RoutingModel.LlmSelected(null);
        default -> throw new IllegalStateException("Unknown routing class: " + className);
    };
}

private static @Nullable AggregationModel mapAggregation(Map<String, Object> attrs) {
    var className = (String) attrs.getOrDefault("aggregation", attrs.get("strategy"));
    if (className == null) return null;
    return switch (className) {
        case String s when s.endsWith("PassThrough") -> new AggregationModel.PassThrough();
        case String s when s.endsWith("CollectAll") -> new AggregationModel.CollectAll();
        case String s when s.endsWith("MajorityVote") -> new AggregationModel.MajorityVote();
        default -> throw new IllegalStateException("Unknown aggregation class: " + className);
    };
}

private static @Nullable DecompositionModel mapDecomposition(Map<String, Object> attrs) {
    var className = (String) attrs.get("decomposition");
    if (className == null) return null;
    return switch (className) {
        case String s when s.endsWith("IdentityDecomposition") -> new DecompositionModel.Identity();
        case String s when s.endsWith("StaticDecomposition") -> new DecompositionModel.Static(List.of());
        default -> throw new IllegalStateException("Unknown decomposition class: " + className);
    };
}
```

When attributes are absent (user didn't specify a strategy),
the mapper returns `null` and `PatternModelCompiler` falls back
to pattern-type defaults — same as before. When present, the
user's choice flows through to the compiled `ExecutionModel`.

### Empty-Name Validation (E24.4)

`PatternDescriptorMapper.toAgentModel()` currently checks
`participant.agentId() != null` but not `!isEmpty()`. Since
`PatternAnnotationStep.stringValue()` returns `""` (not null) for
absent annotation values, `@Agent(systemPrompt="...")` without an
explicit `name` produces an agent with name `""`.

Fix in `toAgentModel()`:
```java
private static AgentModel toAgentModel(AgentParticipant participant) {
    String name = (participant.agentId() != null && !participant.agentId().isEmpty())
        ? participant.agentId() : participant.label();
    if (name == null || name.isEmpty()) {
        throw new IllegalStateException(
            "Agent participant must have a resolvable name via agentId or name attribute");
    }
    return AgentModel.worker(name);
}
```

Additionally, add early validation in `PatternAnnotationStep` to
fail at scan time (better error messages with method/class context):
```java
// In extractParticipants(), after creating the participant:
if (label.isEmpty() && agentId.isEmpty()) {
    throw new IllegalStateException(
        "Agent at position " + i + " on method "
        + method.declaringClass().name() + "." + method.name()
        + " has no resolvable name — provide name or agentId");
}
```

This eliminates all 4 E24 bugs:
- Judge filtering is correct in `PatternDescriptorMapper` (line 15-17)
- Agent refs are live (backed by CDI-resolved `AgentProvider`)
- Strategy attributes are mapped from class-name strings to model
  subtypes in `PatternDescriptorMapper` (see §Strategy Attribute
  Mapping above) and flow through `PatternModelCompiler`
- Names are validated non-empty at scan time and enforced in `toAgentModel()`

---

## CDI/Spring Parity

### Bug Fixes

**E15 — Duplicate NarrativeMemory:** Delete the duplicate producer
at `AgencyBeans.java` line 181-186 (`cbrNarrativeMemory`).

**E13 — ConditionalOnMissingBean types:** Change
`@ConditionalOnMissingBean` to key on the **interface type** (the
SPI), not the concrete default implementation. For example:
```java
// Before: keyed on concrete type
@Bean @ConditionalOnMissingBean
public DefaultCbrOutcomeWeights defaultCbrOutcomeWeights() { ... }

// After: keyed on interface type
@Bean @ConditionalOnMissingBean(CbrOutcomeWeights.class)
public CbrOutcomeWeights defaultCbrOutcomeWeights() { ... }
```

**E16 — Ambiguous resolution:** The `isResolvable()` method returns
`false` for both zero matches AND ambiguous matches. Both
`nullableFrom` and `optionalFrom` use `isResolvable()`, so ambiguous
CDI resolution is silently treated as absent in both helpers.
Additionally, `EngineAdapterBeans` has its own `optionalFrom` with
the same bug.

Fix all three helpers:

**`AgencyBeans.nullableFrom`:**
```java
private static <T> @Nullable T nullableFrom(Instance<T> instance) {
    if (instance.isAmbiguous()) {
        throw new IllegalStateException(
            "Ambiguous CDI resolution for " + instance.toString()
            + " — provide exactly one bean or use @DefaultBean");
    }
    return instance.isResolvable() ? instance.get() : null;
}
```

**`AgencyBeans.optionalFrom`:**
```java
private static <T> Optional<T> optionalFrom(Instance<T> instance) {
    if (instance.isAmbiguous()) {
        throw new IllegalStateException(
            "Ambiguous CDI resolution for " + instance.toString()
            + " — provide exactly one bean or use @DefaultBean");
    }
    return instance.isResolvable() ? Optional.of(instance.get()) : Optional.empty();
}
```

**`EngineAdapterBeans.optionalFrom`** — same fix as above.

Note: `listFrom` is NOT affected — it iterates all instances, which
is correct semantics for ambiguous resolution (multiple beans).

**E14 — Spring test coverage:** Remove the `excludeName` from
`TestApplication`. Add mock beans (via `@MockBean` or `@TestConfiguration`)
for the required dependencies that are not available in test
(e.g., `AgentProvider`, `CbrRecordStore`). The test should verify:
- Context loads successfully
- User-provided SPI beans override `@ConditionalOnMissingBean` defaults
- No `NoUniqueBeanDefinitionException` with custom beans

### CognitionAvatarAdapter Shared Builder

The CDI and Spring paths use fundamentally different construction
APIs:
- **CDI:** `CognitionCoreFactory.create(CognitionConfig.all())` —
  factory method, the factory uses CDI internally to discover
  components, then `core.chainSectionCustomizer(...)`.
- **Spring:** `CognitivePipelineBuilder.create(mood, drives)
  .userModel(...)...build()` — fluent builder, ~30 explicit
  optional parameters, then same section customizer pattern.

The shared builder wraps `CognitivePipelineBuilder` as the unified
construction path — it is the explicit, framework-neutral API that
takes all dependencies as parameters rather than using CDI
discovery internally:

```java
public class CognitionAvatarAdapterBuilder {
    // Required
    private final MoodOrchestrator mood;
    private final DriveOrchestrator drives;

    // Optional (~30 nullable fields matching CognitivePipelineBuilder)
    private @Nullable UserModelOrchestrator userModel;
    private @Nullable MentalModelOrchestrator mentalModel;
    private @Nullable StrategyLearningOrchestrator strategy;
    private @Nullable NarrativeOrchestrator narrative;
    private @Nullable GoalProposalOrchestrator goals;
    // ... (all Optional/Instance-resolved deps)

    // CognitiveGoalOrchestrator construction params
    private @Nullable MindMapStore mindMapStore;
    private @Nullable GoalAppraisal goalAppraisal;
    private @Nullable CaseMemoryStore caseMemoryStore;
    private CognitiveGoalConfig cognitiveGoalConfig;

    // Fluent setters for each optional dep

    public CognitionAvatarAdapter build() {
        var builder = CognitivePipelineBuilder.create(mood, drives)
                .userModel(userModel).mentalModel(mentalModel)
                .strategy(strategy).narrative(narrative)
                .goals(goals)
                // ... wire all optional deps
                .config(CognitionConfig.all());
        var core = builder.build();

        // CognitiveGoalOrchestrator setup (same for both paths)
        CognitiveGoalOrchestrator cognitiveGoals = null;
        if (mindMapStore != null && goalAppraisal != null
                && caseMemoryStore != null) {
            cognitiveGoals = new CognitiveGoalOrchestrator(...);
            core.configureCognitiveGoalOrchestrator(cognitiveGoals);
            core.chainSectionCustomizer(...);
        }

        return new CognitionAvatarAdapter(core, agentRegistry,
                cognitiveGoals);
    }
}
```

Both `AgencyBeans` and `AgencyAutoConfiguration` resolve their
framework-specific optional dependencies (CDI `Instance<T>` /
Spring `Optional<T>`) and pass them to the builder via the fluent
API. The builder contains the wiring logic once. CDI stops using
`CognitionCoreFactory` — breaking change, but the factory was an
unnecessary indirection over `CognitivePipelineBuilder`.

### Missing Spring Beans

Add `@Bean` producers in `AgencyAutoConfiguration` for:

| Class | Guard | Constructor deps |
|---|---|---|
| `ModelPreferenceSignalProvider` | `@ConditionalOnBean(CbrOutcomeWeights.class)` | `CbrOutcomeWeights` |
| `JudgmentProtocol` | `@ConditionalOnBean(ChannelProjector.class)` | `ChannelProjector` |
| `NegotiationProtocol` | `@ConditionalOnBean(ChannelProjector.class)` | `ChannelProjector` |
| `ConversationProtocol` | `@ConditionalOnBean(ChannelProjector.class)` | `ChannelProjector` |
| `SwarmCoordinationListenerBridge` | none | no-arg constructor |
| `LlmTriageHandler` | `@ConditionalOnBean(AgentProvider.class)` | `AgentProvider` |
| `SwarmPromptOutcomeProvider` | none | no-arg constructor |

ASSUMPTION: `ChannelProjector` is provided by qhorus-spring
auto-configuration (`DefaultChannelProjector` is `@ApplicationScoped`
in `casehub-qhorus-runtime-core`; a Spring counterpart must exist
in qhorus-spring). The `@ConditionalOnBean` guard prevents startup
failure when the dependency chain is incomplete.

### Drift Guard

The 7 missing Spring beans are `@ApplicationScoped` classes in
agency-core that CDI auto-discovers via classpath scanning — they
are NOT `@Produces` methods in `AgencyBeans`. A guard that only
compares `@Produces` vs `@Bean` return types would have passed even
before this fix and would not catch future gaps of the same kind.

The drift guard needs two checks:

**Check 1 — Explicit producers:** Reflect over `AgencyBeans`
`@Produces` return types vs `AgencyAutoConfiguration` `@Bean`
return types. Assert the sets are equal (modulo framework-specific
types like `ChannelSummariser` which uses CDI-specific `Event<T>`).
Same for `EngineAdapterBeans` vs `EngineAdapterAutoConfiguration`.

**Check 2 — CDI-discovered beans:** Scan agency-core for
`@ApplicationScoped` and `@jakarta.inject.Singleton` classes that
have `@Inject` constructors or `@Inject` fields. For each, verify
a Spring counterpart exists (a `@Bean` method in
`AgencyAutoConfiguration` returning that type, or a `@Component` /
`@Service` scan). This catches the structural gap that produced
the 7 missing beans.

Add this as a test in `RepositoryHygieneTest` (or a new
`WiringDriftTest` in `spring-integration-test`).

Allowed exceptions documented in-code for beans that legitimately
differ between frameworks.

**Relationship to verify-drift Maven plugin:** `agency-spring/pom.xml`
has a commented-out `verify-drift` plugin execution
(`casehub-platform-spring-generator:verify`). The plugin is active
in several engine-spring modules. Once published to GitHub Packages,
this plugin should be uncommented to provide CI-time verification.
The test-based drift guard is complementary — it catches
CDI-discovered beans that the plugin's `@Produces`-vs-`@Bean`
comparison misses.

---

## Testing Strategy

### New Tests

1. **Annotation `@QuarkusTest`:** Boot a Quarkus app using
   `@Supervisor`, `@Debate`, `@OversightGate` annotations. Verify
   the patterns compile to canonical `PatternModel` and can execute
   with mock agents.

2. **Spring Boot integration test:** Remove `excludeName`, add test
   configuration providing mock/stub dependencies. Verify context
   loads, overrides work, no ambiguity errors.

3. **Deployment module tests:** Verify each `quarkus-extension.properties`
   is generated and contains the correct deployment artifact.

4. **Regression tests per finding:**
   - E5: annotation `@BuildStep` methods produce build items
   - E6: topology compilation with real `AgentProvider` doesn't NPE
   - E13: Spring user bean overrides default without ambiguity
   - E14: Spring context loads with `AgencyAutoConfiguration`
   - E15: single `NarrativeMemory` bean
   - E16: ambiguous CDI resolution throws, not returns null
   - E22: `mvn install` succeeds on JDK 17 and JDK 22+
   - E23: YAML from both `file:` and `jar:` URLs discovered
   - E24: annotation patterns compile correctly (judge not in debaters,
     live agent refs, strategy attributes honoured, non-empty names)

### Existing Test Updates

- **`RecorderWiringTest` — full replacement:** All 11 tests (189
  lines) test the old recorder API (`recorder.createExecutionModel(desc)
  .get()` → per-pattern `build*()` methods). The spec replaces
  the recorder with a single `compilePattern()` method and deletes
  all `build*` methods. The entire test class needs rewriting
  against the new API: construct `PatternDescriptor`, pass to the
  recorder, assert the resulting `ExecutionModel` has the correct
  pattern type, routing, termination, and candidate count. Test
  names and coverage scope remain the same; only the API under
  test changes.

- `RepositoryHygieneTest`: add two-part wiring drift check
  (explicit producers + CDI-discovered beans)

---

## Migration and Compatibility

### Breaking Changes

- **E16 fail-fast:** Any consumer that accidentally depends on
  ambiguous-as-absent behaviour will now get an exception at startup.
  This is intentional — the previous behaviour was a silent bug.

- **Spring @ConditionalOnMissingBean:** Consumers overriding default
  SPI beans via concrete types will need to implement the interface
  type instead. This is the correct Spring pattern.

### Non-Breaking

- `quarkus-extension.properties` addition is purely additive.
- Annotation processor wiring is new functionality (previously dead).
- Shared builder is an internal refactor — public API unchanged.
- Drift guard is a new test, not a code change.

---

## Documentation Updates

Issue #564 acceptance criteria require updates to
`docs/guides/consumer-guide.md`, `contributor-guide.md`, and
`CLAUDE.md` where behaviour or public API changed. Specific
updates needed:

1. **Consumer guide — E16 breaking change:** Ambiguous CDI
   resolution now throws `IllegalStateException` instead of
   silently returning null. Document: if a consumer provides
   multiple beans for the same SPI type without `@DefaultBean`
   qualifiers, startup will now fail with a clear error message.

2. **Consumer guide — E13 Spring @ConditionalOnMissingBean:**
   Spring beans now key on interface types. Document: consumer
   override beans should implement the SPI interface, not extend
   the default concrete class.

3. **Consumer guide — Annotation programming model:** The
   annotation front end (`@Supervisor`, `@Debate`, `@Voting`,
   etc.) is now functional. Document the annotation-based
   programming model with examples.

4. **Contributor guide — Deployment module structure:** Document
   the `quarkus-extension.properties` requirement and the
   pattern for new deployment modules.

5. **CLAUDE.md:** Update any stale references to the annotation
   recorder or CDI/Spring wiring conventions affected by this
   issue.

---

## References

- `agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModel.java` — canonical model (issue #563)
- `agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModelCompiler.java` — single compilation path
- `annotations/runtime/src/main/java/io/casehub/agency/annotations/runtime/PatternDescriptorMapper.java` — annotations → PatternModel mapper
- `engine/annotations/runtime/src/main/resources/META-INF/quarkus-extension.properties` — reference implementation
- `engine/docs/blog/2026-08-17-quarkus-extension-silent-failures.md` — prior art on missing extension properties
- casehubio/agency#563 — canonical PatternModel landed
- casehubio/agency#556 — audit epic
