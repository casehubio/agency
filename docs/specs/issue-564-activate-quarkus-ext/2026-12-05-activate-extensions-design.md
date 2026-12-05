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
                         │
                  PatternModelCompiler
                    + AgentResolver
                         │
                   ExecutionModel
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

3. **.yml inconsistency (E23):** Normalise: all config discovery
   methods accept both `.yaml` and `.yml`.

4. **Package mismatch:** `AgenticYamlProcessor.java` declares
   `package io.casehub.agency.core.yaml.deployment` but lives under
   `io/casehub/agency/agentic/yaml/deployment/` on disk. Fix: align
   the package declaration to the directory structure.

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

Fix: topology compilation should happen at RUNTIME_INIT (which it
already does via `@Record(RUNTIME_INIT)`), where CDI beans are
available. The recorder should accept `AgentProvider` as a CDI
parameter and pass it through. The `AgentProvider` is `@ApplicationScoped`
and provided by platform-agent-api.

---

## Annotation Front End

### Processor Wiring

Wire the 3 existing step classes into the build via new `@BuildStep`
methods in `AgencyAnnotationsProcessor`:

1. **Pattern scan step:** Consume `CombinedIndexBuildItem`, invoke
   `PatternAnnotationStep.scan(index)`, produce
   `PatternDescriptorBuildItem` carrying the list of
   `PatternDescriptor`.

2. **Governance scan step:** Consume `CombinedIndexBuildItem`, invoke
   `GovernanceAnnotationStep.scan(index)`, produce
   `GovernanceDescriptorBuildItem`.

3. **Customize scan step:** Consume `CombinedIndexBuildItem`, invoke
   `CustomizeAnnotationStep.scan(index)`, produce
   `CustomizeBuildItem`.

4. **Record step:** `@Record(RUNTIME_INIT)` — take the build items
   plus a recorder. For each `PatternDescriptor`:
   - Map to `PatternModel` via `PatternDescriptorMapper.map()`
   - Serialise to JSON
   - At runtime, the recorder deserialises and compiles via
     `PatternModelCompiler` with CDI-resolved `AgentResolver`

### Recorder Replacement

Delete the recorder's direct `ExecutionModel` construction methods
(`buildSupervisor`, `buildDebate`, `buildVoting`, etc.). Replace
with:

```java
@Recorder
public class AgencyAnnotationsRecorder {
    public RuntimeValue<ExecutionModel<?>> compilePattern(
            String patternModelJson,
            AgentProvider agentProvider) {
        PatternModel model = deserialise(patternModelJson);
        AgentResolver resolver = name -> AgentRef.external(name,
                ctx -> agentProvider.invoke(...));
        return new RuntimeValue<>(
                PatternModelCompiler.compile(model, resolver));
    }
}
```

This eliminates all 4 E24 bugs:
- Judge filtering is correct in `PatternDescriptorMapper` (line 15-17)
- Agent refs are live (backed by CDI-resolved `AgentProvider`)
- Strategy attributes flow through `PatternModel` →
  `PatternModelCompiler` strategy instantiation
- Names come from `PatternDescriptor.agentId()` or `label()` via
  `PatternDescriptorMapper.toAgentModel()`, never empty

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

**E16 — Ambiguous resolution:** Change `nullableFrom` to throw on
`AmbiguousResolutionException` instead of returning `null`:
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

**E14 — Spring test coverage:** Remove the `excludeName` from
`TestApplication`. Add mock beans (via `@MockBean` or `@TestConfiguration`)
for the required dependencies that are not available in test
(e.g., `AgentProvider`, `CbrRecordStore`). The test should verify:
- Context loads successfully
- User-provided SPI beans override `@ConditionalOnMissingBean` defaults
- No `NoUniqueBeanDefinitionException` with custom beans

### CognitionAvatarAdapter Shared Builder

Extract a `CognitionAvatarAdapterBuilder` in agency-core that
encapsulates the wiring logic:

```java
public class CognitionAvatarAdapterBuilder {
    // All ~30 optional dependencies as nullable fields
    // set via fluent API or simple setters
    public CognitionAvatarAdapter build() { ... }
}
```

Both `AgencyBeans` and `AgencyAutoConfiguration` resolve their
framework-specific optional dependencies (CDI `Instance<T>` or
Spring `Optional<T>`) and pass them to the builder. The builder
contains the wiring logic once.

### Missing Spring Beans

Add `@Bean` producers in `AgencyAutoConfiguration` for:

| Class | Guard |
|---|---|
| `ModelPreferenceSignalProvider` | `@ConditionalOnBean(CbrOutcomeWeights.class)` |
| `JudgmentProtocol` | none (no optional deps) |
| `NegotiationProtocol` | none |
| `ConversationProtocol` | none |
| `SwarmCoordinationListenerBridge` | none (no-arg constructor) |
| `LlmTriageHandler` | `@ConditionalOnBean(AgentProvider.class)` |
| `SwarmPromptOutcomeProvider` | none (no-arg constructor) |

### Drift Guard

Add a test in `RepositoryHygieneTest` (or a new `WiringDriftTest`
in `spring-integration-test`) that:

1. Reflects over `AgencyBeans` — collects all `@Produces` method
   return types
2. Reflects over `AgencyAutoConfiguration` — collects all `@Bean`
   method return types
3. Asserts the sets are equal (modulo framework-specific types like
   `ChannelSummariser` which uses CDI-specific `Event<T>`)
4. Same for `EngineAdapterBeans` vs `EngineAdapterAutoConfiguration`

Allowed exceptions documented in-code for framework-specific beans
that legitimately differ.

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

- `RecorderWiringTest` line 37: fix the assertion that expects 3
  candidates (should be 2 for 2 debaters + 1 judge)
- `RepositoryHygieneTest`: add wiring drift check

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

## References

- `agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModel.java` — canonical model (issue #563)
- `agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModelCompiler.java` — single compilation path
- `annotations/runtime/src/main/java/io/casehub/agency/annotations/runtime/PatternDescriptorMapper.java` — annotations → PatternModel mapper
- `engine/annotations/runtime/src/main/resources/META-INF/quarkus-extension.properties` — reference implementation
- `engine/docs/blog/2026-08-17-quarkus-extension-silent-failures.md` — prior art on missing extension properties
- casehubio/agency#563 — canonical PatternModel landed
- casehubio/agency#556 — audit epic
