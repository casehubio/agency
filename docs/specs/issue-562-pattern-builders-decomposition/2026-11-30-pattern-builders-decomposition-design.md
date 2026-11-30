# Pattern Builders and Decomposition Strategies Design

**Issue:** casehubio/agency#562
**Epic:** casehubio/agency#556 (repository audit)
**Date:** 2026-11-30
**Depends on:** #560 (RunContext), #561 (FailurePolicy, TerminationCondition fixes)

## Problem

Several Java DSL builders silently drop configuration depending on call order, and the decomposition strategies drop plan steps, ignore contracts, or fail with the wrong exception type. Six confirmed findings.

## Findings and Fixes

### A15 — Builder call order silently drops conditions

**Root cause:** `LoopBuilder.maxIterations()` replaces `this.termination` entirely; `exitCondition()` also replaces it. Neither composes. `DebateBuilder.maxRounds()` replaces `this.termination` and clears `convergenceExplicitlySet`; `convergence()` replaces it. The `maxRounds` field is captured by value in `exitCondition`'s lambda, so updating `maxIterations` after `exitCondition` doesn't update the lambda.

**Fix:** Both builders should compose the conditions lazily at `build()` time:
- `LoopBuilder`: store `exitCondition` predicate and `maxIterations` as separate fields. At `build()`, compose: `exitCondition.and(maxIterations)`. Both methods just set their field.
- `DebateBuilder`: store `convergence` and `maxRounds` as separate fields. At `build()`, compose: if `convergence` is set, wrap with `maxRounds` safety cap via `and()`. If `judge` is set, create `JudgeConvergence(judge, maxRounds)`.

### A16 — ConditionalBuilder keeps only the last when()

**Root cause:** `when(Predicate, AgentRef)` replaces `this.routing` and calls `super.agents(agent)` which replaces `candidateSupplier`. Only the last `when()` call survives.

**Fix:** Accumulate branches in a `List<Branch>` where `Branch` is a predicate-agent pair. At `build()`, create a routing strategy that evaluates branches in order, returning the first match. The predicate should be `Predicate<T>` (state) not `Predicate<RoutingCandidate>` — the routing decision is based on the execution state, not the candidate.

### A19 — LlmDecomposition silently drops steps

**Root cause:** When the LLM names an unknown agent, `resolveAgentEntry` returns null and the step is silently skipped (line 266). Same for subtasks at max depth (line 282). The cast to `AgenticDecompositionContext` at line 122 is unchecked. The variant slot at line 144 is hard-coded to `"control"`.

**Fix:**
1. Unknown agent: throw `IllegalArgumentException` with the agent name, task name, and available agents — don't silently drop.
2. Max depth: throw `IllegalStateException` with the subtask name, depth, and maxDepth — don't silently drop.
3. Add an `instanceof` check before the cast, throw `IllegalArgumentException` with a helpful message.
4. Pass the variant slot from `PromptVariantStore` or accept it as a constructor parameter with a `"control"` default.

### A20 — HtnExecutor: OutputContract and precondition never evaluated

**Root cause:** `HtnExecutor` flattens the DAG via `topologicalSort()` and executes steps sequentially via `SequentialRouting`. `OutputContract` on `PrimitiveTask` and `PlannedTask` is never checked after execution. `precondition` on `PrimitiveTask` is never evaluated before dispatch.

**Fix:**
1. Before dispatching each agent, check `PrimitiveTask.precondition()` — if false, return `Failed("Precondition not met")`.
2. After each agent result, check `OutputContract.validate()` on the task — if it fails, return `Failed("Output contract violated")`.
3. The `HtnBuilder.execute()` always creates `defaultInvoker()` — it should use the builder's invoker if one is set.

### A21 — ForwardReasoningDecomposition: empty-agent context

**Root cause:** When a method's strategy is not `SequenceStrategy`, the code creates `new AgenticDecompositionContext<>(state, List.of(), 0)` — empty agent list, no constraints from the original context.

**Fix:** Pass the original context's agents and constraints through. Use `ctx.agents()` and propagate the original context's planning constraints.

### A22 — CapabilityDependencyDecomposition: self-satisfying precondition, bad exception

**Root cause:**
1. When all goals are already met (`unsatisfied.isEmpty()`), throws `IllegalStateException`. Should return an empty/trivial plan.
2. Self-satisfying preconditions: an action whose preconditions overlap its effects can be selected even if the precondition isn't available. The fix needs to check that selected action's preconditions are satisfiable by other actions or already available, not by the action itself.
3. Cycles from DAG construction throw `IllegalArgumentException` — should throw `NoMethodMatchedException` to allow hybrid decomposition fallback.

**Fix:**
1. When unsatisfied is empty, return `DagPlan.empty()` or `DagPlan.sequence(List.of())`.
2. In `findProducer`, exclude actions whose preconditions include the type being searched for (self-satisfying check).
3. Wrap `DagPlan.fromNodes()` in try/catch for `IllegalArgumentException` from cycle detection, re-throw as `NoMethodMatchedException`.

## Implementation Order

No hard dependencies between findings:
1. **A15** (LoopBuilder, DebateBuilder) — builder composition
2. **A16** (ConditionalBuilder) — branch accumulation
3. **A19** (LlmDecomposition) — error reporting instead of silent drops
4. **A20** (HtnExecutor) — contract/precondition evaluation
5. **A21** (ForwardReasoningDecomposition) — context propagation
6. **A22** (CapabilityDependencyDecomposition) — exception handling, self-satisfying check

## References

- LoopBuilder.java:29-47
- DebateBuilder.java:38-48
- ConditionalBuilder.java:27
- LlmDecomposition.java:122,262-283
- HtnExecutor.java:53-115, HtnBuilder.java:56
- ForwardReasoningDecomposition.java:63
- CapabilityDependencyDecomposition.java:56,138
