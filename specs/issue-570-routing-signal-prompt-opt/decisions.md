# Decisions — issue-570-routing-signal-prompt-opt

## D1: Outcome weight scale

**Choice:** Keep agency's [0,1] scale; add CANCELLED as a distinct weight
**Alternatives:**
- Adopt engine's [-1,1] scale — consistency across repos, but agency's CBR scoring doesn't need negative weights
**Rationale:** Agency's scale is simpler and self-contained. Failure=0 is intuitive for similarity-weighted scoring. CANCELLED should be distinct from FAILURE (0.25 vs 0.0) since cancellation is not evidence of incompetence.
**Trade-offs:** If engine consumers compare raw scores across the boundary, the scales differ. Agency scores are relative within a signal provider, so this is acceptable.
**Sources:** `DefaultCbrOutcomeWeights.java:23-28`, issue #570 D24 notes
**Exploration:** quick
**Status:** captured

## D2: PredecessorAnalyser fix vs removal

**Choice:** Fix to use actual predecessor context
**Alternatives:**
- Remove PredecessorAnalyser — eliminates duplication, but loses a genuinely useful signal
- Deduplicate evidence across providers — complex, doesn't fix the fundamental scoring bug
**Rationale:** The predecessor signal is architecturally sound — "how did this candidate perform when preceded by the same worker/capability as in the current case?" is a different question from "how did this candidate perform in multi-step plans?" The implementation just doesn't ask that question yet.
**Trade-offs:** More complex fix than removal. Must compare the current case's actual predecessor (capability + worker) against historical plan traces.
**Sources:** `PredecessorAnalyser.java:61`, `PlanCompositionAnalyser.java`
**Exploration:** quick
**Status:** captured

## D3: Experiment promotion/demotion lifecycle

**Choice:** Min-samples gate + content-hash cooldown
**Alternatives:**
- EMA smoothing on quality score — prevents single-batch noise but adds state complexity
- Both gates — most robust but overengineered for the current consumer base
**Rationale:** Min-samples gate (require `minVariantOutcomes` before evaluating quality floor) prevents premature kills. Content-hash cooldown (record killed variant hashes, skip identical re-creation) prevents deterministic thrash loops. Both are simple, stateless checks.
**Trade-offs:** A bad experiment survives longer before being killed (by design — the current behaviour kills too fast).
**Sources:** `PromptOptimisationBatch.java:80-138`, `SafetyConfig.java`
**Exploration:** quick
**Status:** captured

## D4: Bootstrap path for empty variant store

**Choice:** Auto-create baseline control from signature's base prompt
**Alternatives:**
- First optimiser output becomes control — faster to get a real control, but no baseline to compare against
**Rationale:** When the store is empty, create a variant with empty delta and no examples, activate it as "control". The first optimiser run then creates the first experiment against this baseline. Simple, deterministic, no special cases elsewhere in the lifecycle.
**Trade-offs:** The first control is unoptimised by definition. This is intentional — it establishes the baseline that all future experiments improve upon.
**Sources:** `PromptOptimisationBatch.java:64-106`, issue #570 D4
**Exploration:** quick
**Status:** captured

## D5: Swarm A/B slot consistency

**Choice:** Single slot per SwarmContext, selected once during coordinator build
**Alternatives:**
- Per-signature slot selection (DSPy way) — more granular but complex to wire, and the outcome recorder still needs to know which slot each signature used
**Rationale:** Select the A/B slot once during coordinator build, store it in SwarmContext, and have all prompt sections and the outcome recorder read from there. One selection, one attribution. Eliminates the current bug where builder, few-shot section, and outcome recorder each independently select different slots.
**Trade-offs:** Loses per-signature granularity. Acceptable because swarm signatures are tightly coupled — running team formation on "control" while reasoning runs on "experiment" produces a confounded result anyway.
**Sources:** `SwarmCoordinatorBuilder.java:98`, `SwarmOptimisedFewShotSection.java:40`, `SwarmOutcomeRecorder.java:73`
**Exploration:** quick
**Status:** captured
