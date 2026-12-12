<!-- GENERATED FILE — do not edit directly.
     Edit claude-md.yaml in this repo + platform.yaml in parent,
     then run: python3 ../parent/docs/claude-md/generate.py
     Source: docs/claude-md/template.md + platform.yaml + claude-md.yaml -->

# CLAUDE.md

**Name:** casehub-agency

## CaseHub Platform Context

**This repo:** Agentic orchestration patterns, routing, oversight, conversation

**CaseHub** is a 31-repo Quarkus/Java platform for accountable multi-agent AI systems.
Four tiers:
- **Foundation:** platform, ledger, work, qhorus, eidos, neocortex, connectors, worker, ras, desiredstate, iot, pages, mosaic
- **Orchestration:** engine
- **Integration:** agency, claudony, workers, openclaw, ops, chat-app, casehub-langchain4j
- **Applications:** aml, clinical, devtown, life, drafthouse, quarkmind, soc, fsitrading, scaffold

This repo sits in the **integration** tier.

**Pre-release discipline:**
- Best design is paramount — APIs can change across repos. No backward compatibility constraints.
- Right work in the right repo. Check platform docs first: does this already exist? Is this the right owner?
- Check decisions against the platform for coherence. Don't reinvent what another repo provides.

**Documentation — read via parent, write locally:**

Read all docs — including this repo's — through parent:
- `../parent/docs/INDEX.md` — start here, links to every repo and topic
- `../parent/docs/brief/PLATFORM-BRIEF.md` — full capability catalog
- `../parent/docs/repos/<name>/` — any repo's guides via submodule
- GitHub fallback: `https://raw.githubusercontent.com/casehubio/parent/main/docs/`

Parent aggregates all 31 repos as submodules under `docs/repos/<name>/`.
That includes this repo — don't follow links back into your own repo
through parent; you're already here.

Parent is READ-ONLY. Never commit or write to parent.

Write guide updates to this repo's local copies:
- `docs/guides/consumer-guide.md`
- `docs/guides/contributor-guide.md`

CI syncs local guides into parent's copies automatically.

---

## Project Type

**Type:** java
**Stack:** Java 21 (on Java 26 JVM), Quarkus 3.39.3

---

## Work Tracking

**Issue tracking:** enabled
**Repository:** casehubio/agency

All commits reference an issue — `Refs #N` or `Closes #N`. Before implementation,
check for an active issue. If none, run issue-workflow Phase 1 first.

---

## Documentation Index

| Topic | Document | Section |
|-------|----------|---------|
| Module structure | `docs/guides/contributor-guide.md` | §Module Structure |
| Execution driver internals | `docs/guides/contributor-guide.md` | §Execution Driver Internals |
| Pattern builder architecture | `docs/guides/contributor-guide.md` | §Pattern Builder Architecture |
| Multi-swarm coordination | `docs/guides/contributor-guide.md` | §Multi-Swarm Coordination Architecture |
| Trust routing architecture | `docs/guides/contributor-guide.md` | §Trust Routing Architecture |
| Scope criteria & packages | `docs/guides/consumer-guide.md` | §Scope Criteria |
| Agentic patterns & routing | `docs/guides/consumer-guide.md` | §Root types |
| Protocol playbooks | `docs/guides/consumer-guide.md` | §Protocol Playbooks |
| Configuration | `docs/guides/consumer-guide.md` | §Configuration |
| Canonical pattern model | `docs/guides/contributor-guide.md` | §Canonical Pattern Model Architecture |
| Conversation projection & fold | `docs/guides/contributor-guide.md` | §Conversation Projection and Fold Architecture |
| Cognition integration | `docs/guides/contributor-guide.md` | §Cognition Integration |
| Summarisation pipeline | `docs/guides/contributor-guide.md` | §Summarisation Pipeline Internals |
| Communication dispatch | `docs/guides/consumer-guide.md` | §Communication dispatch |
| Social cognition | `docs/guides/consumer-guide.md` | §Social cognition |
| Boundary rules | `docs/guides/consumer-guide.md` | §Boundary Rules |
| Integration patterns | `docs/guides/consumer-guide.md` | §Key Integration Patterns |

---

## Build & Test

```bash
mvn install -DskipTests -q              # install all modules
mvn verify                               # full test suite
```

**GitHub Packages:** `server-id: github` at `https://maven.pkg.github.com/casehubio/*`

**Use `mvn` not `./mvnw`** — wrapper not configured.

**Versions:** Quarkus `3.39.3`, casehub `0.4-SNAPSHOT`. Bump together across all repos.

---

## Shared Pattern Library

Agency is the shared Java pattern library for agentic orchestration across the platform.
It owns routing strategies, conversation patterns, oversight, and social cognition.
Apps consume `agency-core` (types only, no CDI) unless they need full CDI producers from `agency`.


---

## Critical Gotchas

These cause silent failures — read before making changes in the relevant area.

- **`agency-core` vs `agency`.** `agency-core` has types and logic only, no CDI producers. Apps that don't inject cognitive orchestrators should use `agency-core`. Using `agency` pulls in `AgencyBeans` which may conflict with app-level producers.
- **`@DefaultBean` on `AgentRoutingStrategy`.** `AgencyBeans` produces a default routing strategy. Apps with custom routing (AML, life) must exclude `AgencyBeans` or the specific producer to avoid ambiguity.

---

## IntelliJ MCP Tools

Two servers available: `mcp__intellij__*` and `mcp__intellij-index__*`. Prefer IntelliJ over Bash for all code navigation. Check availability at session start.


---

## Writing Style Guide

Blog and diary entries: load `~/claude-workspace/writing-styles/blog-technical.md` before drafting.
