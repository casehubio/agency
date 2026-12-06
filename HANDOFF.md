# HANDOFF — casehub-agency

## Last Session

Implemented 7 of 12 tasks for #564 (Activate Quarkus extensions, annotation front end and CDI/Spring wiring). All critical bug fixes landed: E5, E6, E13, E15, E16, E22, E23, E24. The annotation recorder was replaced through the canonical PatternModel path — net deletion of ~130 lines. Full reactor build green including speech-demo. Pre-existing MVEL failures (RoutingStrategyRegistryTest, summarisation-yaml) confirmed not regressions.

## Immediate Next Step

Continue with Task 8 — `CognitionAvatarAdapterBuilder` (filed as #596, L/High). This is the shared framework-neutral builder for CDI/Spring parity. After that: Task 9 (7 missing Spring beans + drift guard), Task 10 (#597, package mismatch — 184 files), Tasks 11-12 (docs + verification).

The annotation processor `@BuildStep` wiring (from the plan's Task 5, Steps 6-7) is also incomplete — the recorder uses the canonical path but the deployment processor doesn't yet scan annotations at build time. This should be addressed before closing #564.

## What the Next Session Must Know

- `BeanContainerBuildItem` creates a cycle in the Quarkus build graph when used in `@Record(RUNTIME_INIT)` synthetic bean build steps. Use `Arc.container().instance()` at runtime instead.
- The debate candidate count changed — judges are now excluded from the routing pool. This is semantically correct but is a behavioural change from the old recorder.
- MVEL test failures (`NoClassDefFoundError: DrlVoidVisitorAdapter`) are pre-existing — not from this branch.

## Completed Tasks

- Task 1: CDI ambiguity fail-fast + duplicate NarrativeMemory (E15, E16)
- Task 2: Spring @ConditionalOnMissingBean on SPI interfaces (E13)
- Task 3: quarkus-extension.properties, FeatureBuildItem, AvatarConfigProcessor, JDK 22 fix (E5, E22)
- Task 4: PatternDescriptor governance, strategy mapping, empty-name validation (E24)
- Task 5: Recorder replacement through canonical PatternModel path (E5, E24)
- Task 6: AgentProvider from Arc at runtime in topology compilers (E6)
- Task 7: jar: URL support, .yml consistency in YAML discovery (E23)

## References

- `/Users/mdproctor/claude/casehub/work/wksp/plans/2026-12-05-activate-extensions.md` — implementation plan
- `/Users/mdproctor/claude/casehub/work/wksp/specs/issue-564-activate-quarkus-ext/decisions.md` — 9 design decisions
- casehubio/agency#596 — CDI/Spring parity builder (follow-up)
- casehubio/agency#597 — Package mismatch fix (follow-up)
