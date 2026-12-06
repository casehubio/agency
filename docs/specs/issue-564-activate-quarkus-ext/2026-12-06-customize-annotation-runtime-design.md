# @Customize Annotation Runtime Support

**Issue:** casehubio/agency#595
**Parent:** casehubio/agency#564

## Problem

The `@Customize` annotation scan step (`CustomizeAnnotationStep`) produces
build items for validation, but the new compilation path (`PatternModel` →
`PatternModelCompiler` → `ExecutionModel`) bypasses the builder API that
`@Customize` originally targeted. The scan results are never consumed —
customizers have no effect at runtime.

## Design

### New types in agency-core

**`ModelCustomizer<T>`** — functional interface in
`io.casehub.agency.orchestration.execution`:

```java
@FunctionalInterface
public interface ModelCustomizer<T> {
    ExecutionModel<T> customize(ExecutionModel<T> model);
}
```

**Wither methods on `ExecutionModel<T>`** — convenience methods for
customization. Each returns a new record instance with the specified
component replaced:

- `withRouting(RoutingStrategy<T>)`
- `withTermination(TerminationCondition<T>)`
- `withAggregation(AggregationStrategy<T>)`
- `withActivation(ActivationRule<T>)`
- `withDecomposition(DecompositionStrategy<T>)`
- `withListeners(List<ExecutionEventListener>)`
- `withFailurePolicy(FailurePolicy)`
- `withBackend(ExecutionBackend<T>)`
- `withJudgment(JudgmentPhase<T>)`

### PatternModelCompiler change

Add an overload that accepts customizers:

```java
public <T> ExecutionModel<T> compile(
        PatternModel model,
        AgentResolver resolver,
        List<ModelCustomizer<T>> customizers) {
    ExecutionModel<T> result = compile(model, resolver);
    for (var customizer : customizers) {
        result = customizer.customize(result);
    }
    return result;
}
```

The existing two-arg `compile()` is unchanged — zero breakage for
existing callers.

### CustomizeAnnotationStep changes

Update validation to accept `ExecutionModel<?>` as the first parameter
type instead of a builder type. The `BUILDER_TO_PATTERN` map becomes
unnecessary — `@Customize` methods that take `ExecutionModel<?>` apply
to the pattern declared on the same interface, identified by scanning
for pattern annotations on the declaring class.

**Updated `CustomizeInfo`:** same record, but `builderType` becomes
`modelType` (always `ExecutionModel`) or is removed entirely since all
customizers now target `ExecutionModel`.

### PatternDescriptor change

Add a `List<CustomizerInfo>` field:

```java
public record PatternDescriptor(
        PatternType patternType,
        Map<String, Object> attributes,
        List<AgentParticipant> participants,
        String beanName,
        @Nullable GovernanceModel governance,
        List<CustomizerInfo> customizers
) {
    public record CustomizerInfo(
            String declaringClass,
            String methodName,
            List<String> cdiParameterTypes
    ) {}
}
```

### AgencyAnnotationsProcessor changes

1. Add a `@BuildStep` to call `CustomizeAnnotationStep.scan()` and
   produce a build item (or fold results into `PatternDescriptorBuildItem`)
2. Pass customizer info through to the recorder via `PatternDescriptor`

### AgencyAnnotationsRecorder changes

At runtime (`STATIC_INIT`), for each `PatternDescriptor`:

1. Compile `PatternModel` → `ExecutionModel` as before
2. For each `CustomizerInfo`:
   - Load the declaring class
   - Resolve CDI beans for extra parameters via `Arc.container().instance()`
   - Construct a `ModelCustomizer` that reflectively invokes the method
   - The `@Customize` method signature: `static ExecutionModel<?> customize(ExecutionModel<?> model, ...cdiParams)`
3. Apply all customizers to the compiled model

### Usage

```java
@Debate(maxRounds = 5)
String review(
        @Debater(role = "critic", systemPrompt = "Challenge") AgentRef critic,
        @Judge(systemPrompt = "Judge") AgentRef judge,
        String document);

@Customize
static ExecutionModel<?> customize(ExecutionModel<?> model, MyRoutingStrategy routing) {
    return model.withRouting(routing);
}
```

### Testing

1. **Unit test in agency-core:** `ExecutionModel` wither methods produce
   correct new instances
2. **Unit test in agency-core:** `PatternModelCompiler.compile()` with
   customizer list applies customizations
3. **Deployment test in annotations/deployment:** `@Customize` method is
   invoked at build time, CDI params resolved, and the resulting
   `ExecutionModel` reflects the customization

## References

- `PatternModelCompiler.java:30` — current compilation path
- `ExecutionModel.java:17` — record structure
- `CustomizeAnnotationStep.java:16` — existing build-time scan
- `AgencyAnnotationsProcessor.java:18` — build step pipeline
- `AgencyAnnotationsRecorder.java:13` — runtime compilation
- `CustomizeValidationTest.java:23` — existing validation tests
- engine `CustomizeTest.java` — CaseDefinition.Builder precedent
