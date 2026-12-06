# @Customize Annotation Runtime Support Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Focal issue:** #595 — @Customize annotation runtime support via PatternModelCompiler hook
**Issue group:** #595 (child of #564)

**Goal:** Make `@Customize` methods take effect at pattern compilation time, so annotated customizer methods modify the compiled `ExecutionModel`.

**Architecture:** Add `ModelCustomizer<T>` functional interface and wither methods to `ExecutionModel` (agency-core). Update `PatternModelCompiler` with an overload that applies customizers. Wire `CustomizeAnnotationStep` scan results through `PatternDescriptor` to the recorder, which reflectively invokes customizer methods with CDI-resolved parameters at `STATIC_INIT`.

**Tech Stack:** Java 21, Quarkus deployment/runtime, Jandex, CDI (Arc), JUnit 5, AssertJ, Mockito

## Global Constraints

- No new external dependencies — all types are internal
- `agency-core` is framework-neutral — no CDI annotations in core types
- `ExecutionModel` is a record — wither methods return new instances
- `@Customize` annotation itself lives in engine repo — unchanged
- Pre-existing mvel3 `NoClassDefFoundError` in `RoutingStrategyRegistryTest` is a known issue — exclude from validation

---

## Batch 1: Foundation — ModelCustomizer + ExecutionModel withers + compiler overload

### Task 1: ModelCustomizer interface and ExecutionModel wither methods

**Files:**
- Create: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/ModelCustomizer.java`
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/execution/ExecutionModel.java`
- Create: `agency-core/src/test/java/io/casehub/agency/orchestration/execution/ExecutionModelWitherTest.java`

**Interfaces:**
- Consumes: `ExecutionModel<T>` record (existing)
- Produces: `ModelCustomizer<T>` functional interface, 9 wither methods on `ExecutionModel<T>`

- [ ] **Step 1: Write failing tests for wither methods**

```java
package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.CollectAll;
import io.casehub.agency.orchestration.aggregation.MajorityVote;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.routing.FirstMatchRouting;
import io.casehub.agency.orchestration.routing.RoundRobinRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionModelWitherTest {

    private ExecutionModel<Object> base() {
        return new ExecutionModel<>(
                new FirstMatchRouting<>(c -> true),
                new IdentityDecomposition<>(),
                new OnExplicitDispatch<>(),
                new PassThrough<>(),
                new MaxIterationsTermination<>(5),
                List::of,
                FailurePolicy.defaults(),
                List.of(),
                "test-task",
                PatternType.SUPERVISOR
        );
    }

    @Test
    void withRouting_replacesRouting() {
        var original = base();
        var newRouting = new RoundRobinRouting<Object>();
        var modified = original.withRouting(newRouting);

        assertThat(modified.routing()).isSameAs(newRouting);
        assertThat(modified.termination()).isSameAs(original.termination());
        assertThat(modified.task()).isEqualTo(original.task());
    }

    @Test
    void withTermination_replacesTermination() {
        var original = base();
        var newTerm = new MaxIterationsTermination<Object>(10);
        var modified = original.withTermination(newTerm);

        assertThat(modified.termination()).isSameAs(newTerm);
        assertThat(modified.routing()).isSameAs(original.routing());
    }

    @Test
    void withAggregation_replacesAggregation() {
        var original = base();
        var newAgg = new MajorityVote<Object>();
        var modified = original.withAggregation(newAgg);

        assertThat(modified.aggregation()).isSameAs(newAgg);
    }

    @Test
    void withListeners_replacesListeners() {
        var original = base();
        ExecutionEventListener listener = new ExecutionEventListener() {};
        var modified = original.withListeners(List.of(listener));

        assertThat(modified.listeners()).containsExactly(listener);
        assertThat(original.listeners()).isEmpty();
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn --batch-mode test -pl agency-core -Dtest=ExecutionModelWitherTest`
Expected: FAIL — `withRouting`, `withTermination`, etc. methods do not exist

- [ ] **Step 3: Create ModelCustomizer interface**

```java
package io.casehub.agency.orchestration.execution;

@FunctionalInterface
public interface ModelCustomizer<T> {
    ExecutionModel<T> customize(ExecutionModel<T> model);
}
```

- [ ] **Step 4: Add wither methods to ExecutionModel**

Add these methods to the `ExecutionModel` record body:

```java
public ExecutionModel<T> withRouting(RoutingStrategy<T> routing) {
    return new ExecutionModel<>(routing, decomposition, activation, aggregation, termination,
            candidateSupplier, failurePolicy, listeners, task, patternType, backend, judgment);
}

public ExecutionModel<T> withTermination(TerminationCondition<T> termination) {
    return new ExecutionModel<>(routing, decomposition, activation, aggregation, termination,
            candidateSupplier, failurePolicy, listeners, task, patternType, backend, judgment);
}

public ExecutionModel<T> withAggregation(AggregationStrategy<T> aggregation) {
    return new ExecutionModel<>(routing, decomposition, activation, aggregation, termination,
            candidateSupplier, failurePolicy, listeners, task, patternType, backend, judgment);
}

public ExecutionModel<T> withActivation(ActivationRule<T> activation) {
    return new ExecutionModel<>(routing, decomposition, activation, aggregation, termination,
            candidateSupplier, failurePolicy, listeners, task, patternType, backend, judgment);
}

public ExecutionModel<T> withDecomposition(DecompositionStrategy<T> decomposition) {
    return new ExecutionModel<>(routing, decomposition, activation, aggregation, termination,
            candidateSupplier, failurePolicy, listeners, task, patternType, backend, judgment);
}

public ExecutionModel<T> withListeners(List<ExecutionEventListener> listeners) {
    return new ExecutionModel<>(routing, decomposition, activation, aggregation, termination,
            candidateSupplier, failurePolicy, listeners, task, patternType, backend, judgment);
}

public ExecutionModel<T> withFailurePolicy(FailurePolicy failurePolicy) {
    return new ExecutionModel<>(routing, decomposition, activation, aggregation, termination,
            candidateSupplier, failurePolicy, listeners, task, patternType, backend, judgment);
}

public ExecutionModel<T> withBackend(ExecutionBackend<T> backend) {
    return new ExecutionModel<>(routing, decomposition, activation, aggregation, termination,
            candidateSupplier, failurePolicy, listeners, task, patternType, backend, judgment);
}

public ExecutionModel<T> withJudgment(JudgmentPhase<T> judgment) {
    return new ExecutionModel<>(routing, decomposition, activation, aggregation, termination,
            candidateSupplier, failurePolicy, listeners, task, patternType, backend, judgment);
}
```

- [ ] **Step 5: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl agency-core -Dtest=ExecutionModelWitherTest`
Expected: PASS

- [ ] **Step 6: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/execution/ModelCustomizer.java \
       agency-core/src/main/java/io/casehub/agency/orchestration/execution/ExecutionModel.java \
       agency-core/src/test/java/io/casehub/agency/orchestration/execution/ExecutionModelWitherTest.java
git commit -m "feat(#595): add ModelCustomizer interface and ExecutionModel wither methods

Refs casehubio/agency#595"
```

### Task 2: PatternModelCompiler customizer overload

**Files:**
- Modify: `agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModelCompiler.java`
- Modify: `agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelCompilerTest.java`

**Interfaces:**
- Consumes: `ModelCustomizer<T>` (from Task 1), `ExecutionModel<T>.withRouting()` (from Task 1)
- Produces: `PatternModelCompiler.compile(PatternModel, AgentResolver, List<ModelCustomizer<T>>)` overload

- [ ] **Step 1: Write failing test for compiler with customizers**

Add to `PatternModelCompilerTest.java`:

```java
@Test
void compile_appliesCustomizers() {
    var model = PatternModels.supervisor()
            .agent(AgentModel.named("agent-1"))
            .build();
    var customRouting = new RoundRobinRouting<Object>();
    ModelCustomizer<Object> customizer = m -> m.withRouting(customRouting);

    var result = compiler.compile(model, testResolver(), List.of(customizer));

    assertThat(result.routing()).isSameAs(customRouting);
}

@Test
void compile_chainsCustomizersInOrder() {
    var model = PatternModels.supervisor()
            .agent(AgentModel.named("agent-1"))
            .build();
    var routing1 = new RoundRobinRouting<Object>();
    var routing2 = new FirstMatchRouting<Object>(c -> true);
    ModelCustomizer<Object> first = m -> m.withRouting(routing1);
    ModelCustomizer<Object> second = m -> m.withRouting(routing2);

    var result = compiler.compile(model, testResolver(), List.of(first, second));

    assertThat(result.routing()).isSameAs(routing2);
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelCompilerTest#compile_appliesCustomizers+compile_chainsCustomizersInOrder`
Expected: FAIL — no 3-arg compile method

- [ ] **Step 3: Add the overload to PatternModelCompiler**

Add after the existing `compile` method:

```java
@SuppressWarnings("unchecked")
public <T> ExecutionModel<T> compile(PatternModel model, AgentResolver resolver,
                                      List<ModelCustomizer<T>> customizers) {
    ExecutionModel<T> result = compile(model, resolver);
    for (var customizer : customizers) {
        result = customizer.customize(result);
    }
    return result;
}
```

Add import: `import io.casehub.agency.orchestration.execution.ModelCustomizer;`

- [ ] **Step 4: Run tests to verify they pass**

Run: `mvn --batch-mode test -pl agency-core -Dtest=PatternModelCompilerTest`
Expected: PASS (all tests including new ones)

- [ ] **Step 5: Commit**

```bash
git add agency-core/src/main/java/io/casehub/agency/orchestration/model/PatternModelCompiler.java \
       agency-core/src/test/java/io/casehub/agency/orchestration/model/PatternModelCompilerTest.java
git commit -m "feat(#595): add PatternModelCompiler.compile() overload with customizer list

Refs casehubio/agency#595"
```

## Batch 2: Annotation wiring — deployment scan, descriptor, recorder

### Task 3: Update CustomizeAnnotationStep, PatternDescriptor, and wire through processor and recorder

**Files:**
- Modify: `annotations/deployment/src/main/java/io/casehub/agency/annotations/deployment/CustomizeAnnotationStep.java`
- Modify: `annotations/runtime/src/main/java/io/casehub/agency/annotations/runtime/PatternDescriptor.java`
- Modify: `annotations/deployment/src/main/java/io/casehub/agency/annotations/deployment/AgencyAnnotationsProcessor.java`
- Modify: `annotations/deployment/src/main/java/io/casehub/agency/annotations/deployment/PatternAnnotationStep.java`
- Modify: `annotations/runtime/src/main/java/io/casehub/agency/annotations/runtime/AgencyAnnotationsRecorder.java`
- Modify: `annotations/deployment/src/test/java/io/casehub/agency/annotations/deployment/CustomizeValidationTest.java`

**Interfaces:**
- Consumes: `ModelCustomizer<T>` (Task 1), `PatternModelCompiler.compile(model, resolver, customizers)` (Task 2)
- Produces: End-to-end `@Customize` pipeline: scan → descriptor → recorder → customized `ExecutionModel`

- [ ] **Step 1: Update CustomizeAnnotationStep to validate ExecutionModel param**

Replace the `ABSTRACT_PATTERN_BUILDER` and `BUILDER_TO_PATTERN` constants with an `EXECUTION_MODEL` constant. Update `scan()` to look for `ExecutionModel` as first param type instead of builder types. Remove `validatePatternMatch` (pattern annotation presence is already validated by `PatternAnnotationStep` — the customizer just needs to be on a class with any pattern annotation).

```java
class CustomizeAnnotationStep {

    static final DotName CUSTOMIZE = DotName.createSimple("io.casehub.engine.annotations.Customize");

    static final DotName EXECUTION_MODEL =
            DotName.createSimple("io.casehub.agency.orchestration.execution.ExecutionModel");

    static final Set<DotName> PATTERN_ANNOTATIONS = Set.of(
            PatternAnnotationStep.SUPERVISOR, PatternAnnotationStep.SEQUENCE,
            PatternAnnotationStep.PARALLEL, PatternAnnotationStep.LOOP,
            PatternAnnotationStep.CONDITIONAL, PatternAnnotationStep.DEBATE,
            PatternAnnotationStep.VOTING, PatternAnnotationStep.HTN
    );

    static final Set<String> NON_CDI_PACKAGES = Set.of(
            "java.lang", "java.util", "java.io", "java.math", "java.time"
    );

    record CustomizeInfo(
            String declaringClass,
            String methodName,
            List<String> cdiParameterTypes
    ) {}

    void validate(IndexView index) {
        scan(index);
    }

    List<CustomizeInfo> scan(IndexView index) {
        List<CustomizeInfo> results = new ArrayList<>();

        for (AnnotationInstance ann : index.getAnnotations(CUSTOMIZE)) {
            if (ann.target().kind() != AnnotationTarget.Kind.METHOD) {
                continue;
            }
            MethodInfo method = ann.target().asMethod();

            if (method.parametersCount() == 0) {
                continue;
            }

            Type firstParamType = method.parameterType(0);
            String firstParamName = firstParamType.name().toString();

            if (!EXECUTION_MODEL.toString().equals(firstParamName)) {
                continue;
            }

            validatePatternPresent(method);
            validateReturnType(method);
            List<String> cdiParams = validateAndExtractCdiParams(method);

            results.add(new CustomizeInfo(
                    method.declaringClass().name().toString(),
                    method.name(),
                    cdiParams
            ));
        }

        return results;
    }

    private void validatePatternPresent(MethodInfo method) {
        ClassInfo declaringClass = method.declaringClass();
        boolean hasPattern = false;
        for (MethodInfo m : declaringClass.methods()) {
            for (DotName pattern : PATTERN_ANNOTATIONS) {
                if (m.hasAnnotation(pattern)) {
                    hasPattern = true;
                    break;
                }
            }
            if (hasPattern) break;
        }
        if (!hasPattern) {
            throw new IllegalStateException(
                    "@Customize method " + declaringClass.name() + "." + method.name()
                            + " but the declaring class has no pattern annotation");
        }
    }

    private void validateReturnType(MethodInfo method) {
        Type returnType = method.returnType();
        if (!EXECUTION_MODEL.equals(returnType.name())) {
            throw new IllegalStateException(
                    "@Customize method " + method.declaringClass().name() + "." + method.name()
                            + " must return ExecutionModel<?>");
        }
    }

    private List<String> validateAndExtractCdiParams(MethodInfo method) {
        List<String> cdiParams = new ArrayList<>();
        for (int i = 1; i < method.parametersCount(); i++) {
            Type paramType = method.parameterType(i);
            String typeName = paramType.name().toString();
            if (isNonCdiType(typeName)) {
                throw new IllegalStateException(
                        "@Customize parameter '" + typeName + "' of method "
                                + method.declaringClass().name() + "." + method.name()
                                + " is not a CDI bean — use a CDI-managed type");
            }
            cdiParams.add(typeName);
        }
        return cdiParams;
    }

    private boolean isNonCdiType(String typeName) {
        for (String pkg : NON_CDI_PACKAGES) {
            if (typeName.startsWith(pkg + ".")) {
                return true;
            }
        }
        return typeName.indexOf('.') == -1;
    }
}
```

- [ ] **Step 2: Add declaringClassName and CustomizerInfo to PatternDescriptor**

`PatternAnnotationStep.resolveBeanName()` returns the method name or
annotation `name` attribute — NOT the declaring class. The merge needs
the declaring class to match customizers to their patterns. Add
`declaringClassName` and `customizers` fields:

```java
public record PatternDescriptor(
        PatternType patternType,
        Map<String, Object> attributes,
        List<AgentParticipant> participants,
        String beanName,
        @Nullable GovernanceModel governance,
        String declaringClassName,
        List<CustomizerInfo> customizers
) {
    public PatternDescriptor(PatternType patternType, Map<String, Object> attributes,
                             List<AgentParticipant> participants, String beanName,
                             @Nullable GovernanceModel governance) {
        this(patternType, attributes, participants, beanName, governance, "", List.of());
    }

    public record AgentParticipant(
            String label, String role, String systemPrompt, String agentId, boolean isJudge
    ) {}

    public record CustomizerInfo(
            String declaringClass,
            String methodName,
            List<String> cdiParameterTypes
    ) {}
}
```

Also update `PatternAnnotationStep.scan()` line 78 to pass
`method.declaringClass().name().toString()` as `declaringClassName`.

- [ ] **Step 3: Wire CustomizeAnnotationStep into AgencyAnnotationsProcessor**

Update `scanPatternAnnotations` to also run the customize step and merge results:

```java
@BuildStep
PatternDescriptorBuildItem scanPatternAnnotations(CombinedIndexBuildItem combinedIndex) {
    var patternStep = new PatternAnnotationStep();
    var descriptors = patternStep.scan(combinedIndex.getIndex());

    var customizeStep = new CustomizeAnnotationStep();
    var customizers = customizeStep.scan(combinedIndex.getIndex());

    var enriched = mergeCustomizers(descriptors, customizers);
    return new PatternDescriptorBuildItem(enriched);
}

private List<PatternDescriptor> mergeCustomizers(
        List<PatternDescriptor> descriptors,
        List<CustomizeAnnotationStep.CustomizeInfo> customizers) {
    if (customizers.isEmpty()) {
        return descriptors;
    }
    var byClass = new java.util.HashMap<String, List<PatternDescriptor.CustomizerInfo>>();
    for (var c : customizers) {
        byClass.computeIfAbsent(c.declaringClass(), k -> new java.util.ArrayList<>())
                .add(new PatternDescriptor.CustomizerInfo(
                        c.declaringClass(), c.methodName(), c.cdiParameterTypes()));
    }
    return descriptors.stream()
            .map(d -> {
                var match = byClass.getOrDefault(d.declaringClassName(), List.of());
                if (match.isEmpty()) {
                    return d;
                }
                return new PatternDescriptor(d.patternType(), d.attributes(),
                        d.participants(), d.beanName(), d.governance(),
                        d.declaringClassName(), match);
            })
            .toList();
}
```

Matching is by `declaringClassName` — both the pattern method and the
`@Customize` method live on the same interface/class.

- [ ] **Step 4: Update AgencyAnnotationsRecorder to apply customizers**

```java
@SuppressWarnings({"unchecked", "rawtypes"})
public RuntimeValue<ExecutionModel<Object>> createExecutionModel(PatternDescriptor desc) {
    var model    = PatternDescriptorMapper.map(desc);
    var compiler = new PatternModelCompiler(null);
    AgentResolver resolver = agent ->
            AgentRef.external(agent.name(), ctx ->
                    CompletableFuture.failedFuture(
                            new UnsupportedOperationException(
                                    "Invoke via CDI-resolved AgentProvider at runtime")));

    if (desc.customizers().isEmpty()) {
        return new RuntimeValue<>((ExecutionModel) compiler.compile(model, resolver));
    }

    List<ModelCustomizer<Object>> customizers = new ArrayList<>();
    for (var info : desc.customizers()) {
        customizers.add(buildCustomizer(info));
    }
    return new RuntimeValue<>((ExecutionModel) compiler.compile(model, resolver, customizers));
}

@SuppressWarnings({"unchecked", "rawtypes"})
private ModelCustomizer<Object> buildCustomizer(PatternDescriptor.CustomizerInfo info) {
    return executionModel -> {
        try {
            Class<?> declaringClass = Class.forName(info.declaringClass());
            Class<?>[] paramTypes = new Class<?>[1 + info.cdiParameterTypes().size()];
            paramTypes[0] = ExecutionModel.class;
            for (int i = 0; i < info.cdiParameterTypes().size(); i++) {
                paramTypes[i + 1] = Class.forName(info.cdiParameterTypes().get(i));
            }
            var method = declaringClass.getDeclaredMethod(info.methodName(), paramTypes);
            method.setAccessible(true);

            Object[] args = new Object[paramTypes.length];
            args[0] = executionModel;
            for (int i = 0; i < info.cdiParameterTypes().size(); i++) {
                args[i + 1] = io.quarkus.arc.Arc.container()
                        .instance(paramTypes[i + 1]).get();
            }
            return (ExecutionModel<Object>) method.invoke(null, args);
        } catch (Exception e) {
            throw new RuntimeException(
                    "Failed to invoke @Customize method " + info.declaringClass()
                            + "." + info.methodName(), e);
        }
    };
}
```

Add imports: `import io.casehub.agency.orchestration.execution.ModelCustomizer;`, `import io.casehub.agency.orchestration.execution.ExecutionModel;`, `import java.util.ArrayList;`

- [ ] **Step 5: Update CustomizeValidationTest for ExecutionModel-based contract**

Update the test fixtures to use `ExecutionModel<?>` instead of builder types:

```java
interface ValidCustomizedDebate {
    @Debate(maxRounds = 5)
    String review(
            @Debater(role = "critic", systemPrompt = "Challenge") AgentRef critic,
            @Judge(systemPrompt = "Judge") AgentRef judge,
            String document);

    @Customize
    static ExecutionModel<?> customize(ExecutionModel<?> model, TestCdiBean myBean) {
        return model;
    }
}

interface ValidCustomizedSupervisor {
    @Supervisor(maxIterations = 10)
    String triage(
            @Agent(name = "a", systemPrompt = "p") AgentRef a);

    @Customize
    static ExecutionModel<?> customize(ExecutionModel<?> model) {
        return model;
    }
}

interface BadCustomizeNonCdiParam {
    @Debate(maxRounds = 5)
    String review(
            @Debater(role = "a", systemPrompt = "p") AgentRef a,
            String doc);

    @Customize
    static ExecutionModel<?> customize(ExecutionModel<?> model, String notCdiBean) {
        return model;
    }
}

interface BadCustomizeNoPatternMatch {
    @Customize
    static ExecutionModel<?> customize(ExecutionModel<?> model) {
        return model;
    }
}
```

Update `rejects_customize_with_mismatched_builder` → `rejects_customize_without_pattern_annotation` to match the new validation.

Add a new test for return type validation:

```java
interface BadCustomizeVoidReturn {
    @Debate(maxRounds = 5)
    String review(
            @Debater(role = "a", systemPrompt = "p") AgentRef a,
            String doc);

    @Customize
    static void customize(ExecutionModel<?> model) {
    }
}

@Test
void rejects_customize_with_void_return() throws IOException {
    Index index = indexClasses(BadCustomizeVoidReturn.class);
    var step = new CustomizeAnnotationStep();

    assertThatThrownBy(() -> step.validate(index))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("must return ExecutionModel");
}
```

- [ ] **Step 6: Run all tests**

Run: `mvn --batch-mode test -pl annotations/runtime,annotations/deployment -Dsurefire.excludes='**/RoutingStrategyRegistryTest.java'`
Expected: PASS

- [ ] **Step 7: Run full reactor build**

Run: `mvn --batch-mode install -pl '!summarisation-yaml' -Dsurefire.excludes='**/RoutingStrategyRegistryTest.java'`
Expected: PASS — all 21 modules compile and test successfully

- [ ] **Step 8: Commit**

```bash
git add annotations/ agency-core/
git commit -m "feat(#595): wire @Customize through deployment scan to runtime customization

CustomizeAnnotationStep now validates ExecutionModel<?> first param.
PatternDescriptor carries CustomizerInfo through to the recorder.
AgencyAnnotationsRecorder reflectively invokes customizer methods
with CDI-resolved parameters.

Refs casehubio/agency#595"
```

## References

- [2026-12-06-customize-annotation-runtime-design.md] — design spec
- `PatternModelCompiler.java:30` — compilation path
- `ExecutionModel.java:17` — record structure
- `CustomizeAnnotationStep.java:16` — build-time scan
- `AgencyAnnotationsProcessor.java:18` — build step pipeline
- `AgencyAnnotationsRecorder.java:13` — runtime recorder
- `PatternDescriptor.java:10` — descriptor record
- `CustomizeValidationTest.java:23` — validation tests
- engine `CustomizeTest.java` — CaseDefinition.Builder precedent
- GitHub #595 — focal issue
- GitHub #564 — parent activation issue
