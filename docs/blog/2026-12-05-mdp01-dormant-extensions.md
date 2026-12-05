---
layout: post
title: "Nine Findings, One Architecture"
date: 2026-12-05
entry_type: note
subtype: diary
projects: [casehubio/agency]
tags: [quarkus, cdi, spring, annotations, deployment, architecture]
---

# Nine Findings, One Architecture

The audit epic surfaced something uncomfortable about agency's extension infrastructure: none of the four Quarkus deployment modules were actually discoverable as extensions. Zero `quarkus-extension.properties` files in the entire repo. The annotation processor had a `feature()` method and nothing else — three fully-implemented step classes sitting right there in the same package, never called. The CDI and Spring wiring classes had drifted apart with no guard, and seven `@ApplicationScoped` beans in agency-core had no Spring counterpart at all.

The kind of infrastructure that looks complete from a distance but falls apart the moment someone tries to use it.

## The Findings

Nine findings across three areas. The deployment module issues were straightforward — missing metadata, a phantom file exclusion in the pom (`AvatarSpeechProcessor.java` doesn't exist; the actual JDK 22 reference is `AvatarRecorder`), YAML discovery that silently skips anything from a JAR. But the annotation recorder was worse than expected.

Four bugs, all latent because the processor never called the steps:

1. The judge participates as a debater in every debate pattern — `buildDebate` includes all agents without filtering.
2. Every `AgentRef` is wired to `CompletableFuture.failedFuture()` — invoking any agent throws immediately.
3. `@Supervisor(routing = RoundRobinRouting.class)` extracts the class name and throws it away — strategy attributes are silently ignored.
4. `@Agent` without an explicit name produces label `""` — multiple unnamed agents all collide.

The CDI/Spring wiring drift was structural. `AgencyBeans` has ~35 producers; `AgencyAutoConfiguration` has ~33, mirrored by hand. The `CognitionAvatarAdapter` construction diverged significantly — CDI uses `CognitionCoreFactory` with about 10 parameters, Spring uses `CognitivePipelineBuilder` with 30. The Spring integration test excludes the auto-configuration class entirely.

## One Path

The design decision that ties it all together: every front end targets the canonical `PatternModel` from #563. No front end constructs `ExecutionModel` directly.

![Canonical model convergence](images/564-canonical-path.svg)

The annotation recorder's four bugs all disappear when we delete it. `PatternDescriptorMapper` already maps annotations to `PatternModel` correctly — it filters the judge, it resolves names, it carries governance. `PatternModelCompiler` handles the rest. The recorder replacement is a net code deletion.

For the CDI/Spring parity, the fix is a shared builder in agency-core. Both wiring classes resolve their framework-specific optional dependencies and pass them to the same builder. A reflective drift guard in `RepositoryHygieneTest` catches missing bean types; the shared builder prevents internal wiring divergence. Two mechanisms for two failure modes.

## What the Review Caught

Claude ran a 3-round adversarial review against the spec and caught 17 issues I'd missed. The most important: `PatternDescriptorMapper` doesn't actually map strategy attributes — it passes `null` for routing, aggregation, and decomposition in `SharedPatternConfig`. Fixing the recorder bug by deleting the recorder only works if the mapper does the mapping. Without the review catching that gap, `@Supervisor(routing = RoundRobinRouting.class)` would still silently produce `FirstMatchRouting`.

The review also caught that my original plan to serialise `PatternModel` as JSON through the Quarkus build/runtime boundary wouldn't work — `PatternModel` is a sealed interface hierarchy with no Jackson annotations. The fix: pass `PatternDescriptor` directly. It's a record of simple types, fully Quarkus-recordable as bytecode.

## The Plan

Twelve tasks in five batches. The batches are designed as safe wrap points — each leaves the build green and the codebase in a coherent state. CDI/Spring bug fixes first (independent, quick), then annotation front end activation, then deployment deep fixes, then full CDI/Spring parity with the shared builder and drift guard, then documentation.

The package mismatch in `agentic-yaml` is in there too — seven classes declare `io.casehub.agency.core.yaml.*` but live under `io/casehub/agency/agentic/yaml/*/`. The kind of thing that works until someone tries to find a class by its package name.