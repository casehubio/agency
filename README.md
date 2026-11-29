# casehub-agency

[![Build](https://github.com/casehubio/agency/actions/workflows/publish.yml/badge.svg?branch=main)](https://github.com/casehubio/agency/actions/workflows/publish.yml)

Reusable building blocks for CaseHub applications — composed from qhorus, engine, and work primitives.

## What This Is

A library of pre-composed interaction patterns that sit between the foundation modules (qhorus, engine, work) and application-tier repos (aml, clinical, life, etc.). Each block encapsulates a coordination pattern that would otherwise be duplicated across applications.

## Modules

A multi-module Maven reactor. The root `pom.xml` is the source of truth for the module list.

| Module | What it holds |
|--------|---------------|
| `agency-core` | The framework-neutral code — orchestration, deliberation, perception, governance, communication, optimisation, social, stigmergy |
| `agency` | CDI wiring for `agency-core` (Quarkus), and most of its tests |
| `agency-spring` | Spring Boot auto-configuration for `agency-core` |
| `summarisation-api`, `cloudevents`, `summarisation-yaml`, `summarisation-yaml-deployment` | The summarisation SPI, its CloudEvent bridge, and its YAML front end |
| `agentic-yaml`, `agentic-yaml-deployment`, `avatar-yaml` | YAML front ends for agentic orchestration and avatar speech wiring |
| `annotations` | Annotation front end (`runtime` and `deployment`) |
| `engine-adapter-core`, `engine-adapter`, `engine-adapter-spring` | Runs agentic patterns inside the engine's worker pipeline |
| `spring-integration-test` | Checks the Spring modules compose into a working application |
| `speech-api`, `speech-ws`, `speech-deployment`, `speech-demo` | Avatar speech pipeline. The STT/TTS SPIs and the sherpa-onnx implementation live in the connectors repo (`casehub-connectors-voice-spi`, `casehub-connectors-voice-sherpa`) |

## Dependencies

`agency-core` compiles against the API modules of the foundation, never their runtimes:

```
casehub-agency-core
├── casehub-qhorus-api    (channels, commitments, speech acts)
├── casehub-work-api      (work items, task lifecycle)
├── casehub-engine-api    (cases, plans, routing)
├── casehub-eidos-api     (agent identity, prompts)
└── casehub-worker-api    (workers)
```

Platform, ledger and neocortex APIs are `provided`: the features that use them activate when the consumer has them on the classpath.

## Build

```bash
mvn --batch-mode install
```

Most tests for `agency-core` live in the `agency` module. After changing `agency-core`, install it (`mvn -o install -pl agency-core -DskipTests`) before running tests with `-pl agency`.

## Adding a New Block

1. Create a package under `io.casehub.agency.<name>` in `agency-core`
2. Compose from qhorus, engine, and work SPIs — blocks never depend on runtime implementations
3. Add tests using `casehub-qhorus-testing` and `casehub-engine-testing` for in-memory stores
4. Keep `agency-core` framework-neutral: it is not Jandex-indexed. Expose a new bean by adding a producer to `AgencyBeans` in the `agency` module (which is indexed) and the matching `@Bean` to `AgencyAutoConfiguration` in `agency-spring`

## Part of

[CaseHub](https://github.com/casehubio) — Epic [#310](https://github.com/casehubio/parent/issues/310)
