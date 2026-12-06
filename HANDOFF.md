# HANDOFF — casehub-agency

## Last Session

Completed #564 and #596 on stacked branches. All annotation processor wiring is live — `@Supervisor`, `@Debate` etc. compile through the canonical `PatternModel` path and register as `ExecutionModel` synthetic beans at build time. CDI/Spring parity achieved: shared `CognitionAvatarAdapterBuilder`, 7 missing Spring beans added, source-parsing drift guard in `RepositoryHygieneTest`. Full reactor build green (excluding pre-existing MVEL failures).

## Immediate Next Step

#597 — Fix agentic-yaml package mismatch (M/Med). 184 files in `agentic-yaml` declare `io.casehub.agency.core.yaml.*` but live under `io/casehub/agency/agentic/yaml/`. This is an IntelliJ rename session — use `ide_refactor_rename` or `ide_move_file`, not text editing.

After that: #595 (@Customize runtime support, S/Med), #598 (Spring test activation, S/Med).

## What the Next Session Must Know

- `BeanContainerBuildItem` creates a cycle in the Quarkus build graph when used in `@Record(RUNTIME_INIT)` synthetic bean build steps. Use `Arc.container().instance()` at runtime instead.
- MVEL test failures (`NoClassDefFoundError: DrlVoidVisitorAdapter`) are pre-existing — not from this branch. Skip `summarisation-yaml` and `agentic-yaml` modules for full builds.
- The CDI/Spring drift guard (`RepositoryHygieneTest.cdiAndSpringProducersParity`) compares `@Produces` and `@Bean` method names. When adding a new CDI producer, add the matching Spring bean or update the allowed-exception list.
- #564 is marked done on its branch; #596 is marked done on its stacked branch. Both await `work end` to land.

## Completed (this session)

- #564 Task 5 Steps 6-7: Annotation processor @BuildStep pipeline — `scanPatternAnnotations`, `validateGovernanceAnnotations`, `compilePatterns` with `PatternDescriptorBuildItem`
- #564 Task 11: Documentation updates (consumer guide, contributor guide, CLAUDE.md)
- #596: `CognitionAvatarAdapterBuilder` extraction, 7 missing Spring beans, drift guard, review fixes

## References

- `/Users/mdproctor/claude/casehub/work/wksp/plans/2026-12-05-activate-extensions.md` — implementation plan
- casehubio/agency#597 — Package mismatch fix (next)
- casehubio/agency#595 — @Customize runtime support
- casehubio/agency#598 — Spring test activation
