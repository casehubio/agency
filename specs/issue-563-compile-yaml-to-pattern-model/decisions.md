## D1: Canonical model architecture

**Choice:** New declarative `PatternModel` record hierarchy in agency-core
**Alternatives:**
- Fix PatternCompiler + AgentResolver only — smaller change but each front end keeps its own compiler, drift remains structurally possible, and ExecutionModel can't satisfy equality testing
- Promote PatternDefinition to agency-core — reuses existing records but drags YAML-specific concerns (Jackson annotations, kebab-case aliases) into the core module
**Rationale:** The acceptance criterion requires equality testing between YAML and Java DSL outputs. ExecutionModel holds lambdas and live objects — two instances can't be compared. A clean declarative model in agency-core is the right level of abstraction: comparable, serialisable, testable. Single compilation path eliminates structural drift.
**Trade-offs:** Most code of the three options. Existing Java DSL builders need a parallel path or deprecation.
**Sources:** PatternCompiler.java, ExecutionModel.java, PatternDescriptor.java, Patterns.java, PatternWorkerFunctionProvider.java, issue #563
**Exploration:** quick
**Status:** captured

## D2: Agent resolution timing

**Choice:** Late binding with explicit validation — compiler produces declarative model with string agent names, resolution to live AgentRef happens at execution time via a resolver supplied by the runtime. An explicit `PatternModelValidator.validate(model, registry)` API catches unresolvable agent names and type mismatches before execution. The compilation step PatternModel → ExecutionModel itself serves as the typed resolution boundary — PatternModel is unresolved, ExecutionModel is resolved.
**Alternatives:**
- Early binding at compile time — caller passes registry to compiler, fails if name unresolvable. Too rigid: same YAML definition should work in test harness, engine adapter, and standalone contexts with different agent pools.
- Two-phase with separate resolved type — compile() returns unresolved model, resolve(registry) returns a ResolvedPatternModel. Adds a third model type (PatternModel, ResolvedPatternModel, ExecutionModel) without proportional architectural benefit — the PatternModel → ExecutionModel step already IS the resolution boundary.
**Rationale:** Late binding matches how the engine adapter and annotation front end already work — they have string agent IDs that are resolved by the runtime. It also supports test harnesses that substitute mock agents without recompiling. The explicit validation API addresses the need for pre-execution error detection without introducing a third model type.
**Trade-offs:** Errors from unresolvable agent names surface at execution time unless the caller explicitly validates. The validation API is optional — callers that skip it get runtime errors. This is acceptable because: (1) the compilation step (PatternModel → ExecutionModel) fails fast on unresolvable names anyway, and (2) callers that need early detection (linting, IDE tooling) can call validate explicitly.
**Sources:** PatternDescriptor.java (annotations already use string agentId), PatternWorkerFunctionProvider.java (engine adapter already resolves at runtime)
**Exploration:** quick
**Status:** revised — added explicit validation API; rejected separate ResolvedPatternModel type

## D3: Engine adapter consolidation

**Choice:** PatternCompiler becomes the single compilation path — engine adapter delegates to it instead of maintaining a hand-rolled JsonNode parser
**Alternatives:**
- Keep dual implementations — no reason to; they've drifted and both are broken in the same way (placeholder agents)
**Rationale:** One compilation path eliminates structural drift. The engine adapter's parser exists because PatternCompiler didn't work, not because it serves a different purpose.
**Trade-offs:** Engine adapter gains a dependency on agentic-yaml (or on agency-core if PatternModel + compiler live there). PatternWorkerFunctionProvider's judgment config parsing must be preserved.
**Depends on:** D1 (canonical model architecture) — where the compiler and model live determines the dependency direction
**Sources:** PatternWorkerFunctionProvider.java, PatternCompiler.java
**Exploration:** quick
**Status:** revised — added explicit dependency on D1

## D4: Model shape — sealed per-topology

**Choice:** Sealed interface with one record variant per pattern type, each carrying only the fields that apply
**Alternatives:**
- Single flat record with PatternType discriminator + nullable optional fields — simpler to construct but loses type safety (nothing prevents setting maxRounds on a Loop)
**Rationale:** Type-safe: a Debate has maxRounds, a Loop has maxIterations, never both. Mirrors PatternDefinition's proven shape. Pattern-exhaustive switch expressions catch missing cases at compile time.
**Trade-offs:** More record types to maintain. Shared fields use composition — each variant wraps a `SharedPatternConfig` record carrying the 12 common fields (name, description, routing, termination, aggregation, activation, decomposition, failurePolicy, task, agents, judgment, governance). Access via `config()` accessor. This avoids the 108-field-declaration explosion of PatternDefinition's flat approach while keeping each variant type-safe and exhaustively switchable.
**Depends on:** D1 (canonical model architecture)
**Sources:** PatternDefinition.java (agentic-yaml sealed interface structure)
**Exploration:** quick
**Status:** revised — specified composition approach for shared fields

## D5: Strategy representation — sealed config records

**Choice:** Each strategy family (routing, termination, aggregation, activation) is a sealed interface with record variants carrying configuration data. The compiler maps variant → live strategy instance.
**Alternatives:**
- String-keyed registry with Map config bag — open for extension but loses type safety and makes equality testing harder
- Reuse existing spec records from agentic-yaml — avoids duplication but drags YAML concerns (Jackson annotations) into agency-core
**Rationale:** Sealed records give a closed, type-safe, comparable set. Each variant documents exactly what configuration it needs. The compiler's switch is exhaustive — adding a new strategy forces handling.
**Trade-offs:** Adding a new strategy type requires changing the sealed interface (a source change, not just registration). Acceptable for a closed set of well-known strategies.
**Depends on:** D1 (canonical model architecture)
**Sources:** RoutingStrategy variants (SequentialRouting, RoundRobinRouting, etc.), TerminationCondition variants (MaxIterationsTermination, GoalReached, etc.)
**Exploration:** quick
**Status:** captured

## D6: Agent spec shape — sealed per-kind (5 variants)

**Choice:** Sealed interface with 5 record variants matching AgentRefSpec: Worker, Channel, Human, External, Composed. Each carries the fields that apply to its kind. Channel carries channelId (a definition-time field that cannot be deferred to resolution). Composed carries a nested PatternModel. Worker, Human, and External carry name, description, capabilities, model.
**Alternatives:**
- Named + Composed (2 variants) — collapses Worker/Channel/Human/External into a single Named record. Loses channelId data (Channel-specific) and author intent (type discrimination). The resolver must re-derive information the YAML author already declared.
- Named + Channel + Composed (3 variants) + AgentKind enum on Named — captures the structural difference (channelId) without duplicating identical field sets across Worker/Human/External. Fewer types but nested switch required for kind discrimination.
**Rationale:** AgentRefSpec.Channel carries a channelId field that the YAML author specifies at definition time — it is not a resolution-time discovery. Collapsing to Named loses this data, requiring nullable fields or a property bag, which contradicts the type-safety goals of D4 and D5. Keeping 5 variants also preserves the author's declared agent type, enabling validation that a worker-declared agent resolves to a worker, not silently to a channel. The 5-variant approach is consistent with D4 (sealed per-topology) and D5 (sealed per-strategy) — each variant documents exactly what fields apply.
**Trade-offs:** Worker, Human, and External share identical field sets — 3 record declarations with 4 fields each. This is minimal duplication and consistent with PatternDefinition's accepted approach. The benefit (exhaustive switch without nested kind checks, explicit type discrimination) outweighs the cost.
**Depends on:** D1 (canonical model architecture), D2 (late binding)
**Sources:** AgentRefSpec.java (5 YAML variants — Channel has channelId), AgentRef.java (5 runtime variants — ChannelAgent has UUID channelId + handler), PatternDescriptor.AgentParticipant (string agentId)
**Exploration:** quick
**Status:** revised — expanded from 2 to 5 variants after R1-06 identified channelId data loss and type discrimination value

## D7: Parallel builder sets — declarative and live

**Choice:** Add new declarative builders (PatternModels.supervisor(), .debate(), etc.) that produce PatternModel. Keep existing live builders (Patterns.supervisor(), .debate(), etc.) that produce ExecutionModel unchanged. The two builder sets serve different use cases and intentionally differ in expressiveness.
**Alternatives:**
- Rewrite existing builders to target PatternModel — eliminates the live builder API's ability to accept lambda strategies, live AgentRef objects, and custom TerminationCondition instances. This is a capability regression, not just a migration.
- PatternModel for declarative only, no Java DSL builders — equality testing between YAML and Java DSL is impossible without builders that produce PatternModel.
**Rationale:** The existing Patterns.* builders accept live strategy instances (RoutingStrategy<T>, TerminationCondition<T>) and live AgentRef objects — including lambdas. PatternModel is a declarative data model and cannot represent lambdas or live objects. Rewriting the existing builders to target PatternModel would remove programmatic functionality with no path to recovery. The parallel approach preserves full programmatic power while adding declarative builders for the equality-testing acceptance criterion. The two sets SHOULD differ — PatternModels can't express lambdas (declarative), Patterns can't be equality-tested (live). This is an intentional difference between a declarative data model and a live execution model, not "drift."
**Trade-offs:** Two builder APIs to maintain. Users must choose the right entry point. Mitigated by clear naming: PatternModels for declarative patterns (comparable, serialisable), Patterns for programmatic patterns (full expressiveness).
**Depends on:** D1 (canonical model architecture), D4 (model shape), D5 (strategy representation)
**Sources:** Patterns.java, AbstractPatternBuilder.java (accepts RoutingStrategy<T>, TerminationCondition<T>, AgentRef — live objects), all *Builder classes
**Exploration:** quick
**Status:** revised — changed from "rewrite existing builders" to "parallel builder sets" after R1-07 identified capability regression

## D8: Annotation front-end compilation path

**Choice:** PatternAnnotationStep's PatternDescriptor compiles to PatternModel, not directly to ExecutionModel. A PatternDescriptorCompiler maps the flat PatternDescriptor (PatternType + Map<String, Object> attributes + List<AgentParticipant>) into the typed PatternModel hierarchy. All front-ends (YAML, annotations, Java DSL, engine adapter) converge on PatternModel.
**Alternatives:**
- PatternDescriptor → ExecutionModel directly — simpler for the annotation path but maintains a separate compilation path that can drift. Equality testing between annotation-defined and YAML-defined patterns is impossible.
- Merge PatternDescriptor into PatternModel — PatternDescriptor serves build-time annotation scanning (Jandex) and carries a beanName; PatternModel serves runtime compilation. Different lifecycle concerns.
**Rationale:** The design's core principle is "single compilation path eliminates structural drift." PatternDescriptor is a fourth front-end (alongside YAML, Java DSL, engine adapter). If it bypasses PatternModel, there are two divergent compilation paths. Routing all front-ends through PatternModel ensures consistency and enables equality testing across all front-ends.
**Trade-offs:** PatternDescriptor → PatternModel mapping must interpret the untyped attributes map to construct typed PatternModel records. This is a one-time mapping step that validates annotation inputs against the typed model.
**Depends on:** D1 (canonical model architecture), D4 (model shape)
**Sources:** PatternAnnotationStep.java, PatternDescriptor.java (flat record with PatternType, Map<String, Object>, List<AgentParticipant>)
**Exploration:** surfaced by review — implicit decision made explicit
**Status:** captured

## D9: Governance representation in PatternModel

**Choice:** PatternModel carries governance configuration (oversight classification, trust-weighted routing, CBR routing, attestation) as part of the shared config. The governance records mirror GovernanceSpec's structure (OversightConfig, TrustRoutingConfig, CbrRoutingConfig, AttestationConfig) without Jackson annotations.
**Alternatives:**
- Omit governance from PatternModel — the model is intentionally incomplete relative to the YAML surface. Governance fields are dropped during compilation. This would lose information the YAML author specified and block the governance-by-declaration story.
- Defer until governance is wired — add governance fields to PatternModel only when the platform implements governance-by-declaration. This risks a breaking change to the sealed hierarchy later and is inconsistent with "design for quality alone."
**Rationale:** Issue #563's E11 finding confirms governance fields are "parsed and ignored" — the compiler reads them but doesn't wire them. The canonical model should be a faithful representation of the declarative pattern, including governance. Carrying unused fields now is better than losing information and retrofitting later. When the platform implements governance-by-declaration, the model already carries the configuration.
**Trade-offs:** PatternModel carries governance records that are currently unused at execution time. The compilation step (PatternModel → ExecutionModel) passes them through or ignores them until governance is wired. Minimal code cost for future-proofing.
**Depends on:** D1 (canonical model architecture), D4 (model shape)
**Sources:** GovernanceSpec.java (4 nested records: OversightSpec, TrustRoutingSpec, CbrRoutingSpec, AttestationSpec), PatternDefinition (governance on every variant), issue #563 E11
**Exploration:** surfaced by review — implicit decision made explicit
**Status:** captured
