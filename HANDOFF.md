# HANDOFF — casehub-agency

## Last Session

Completed #572 (stigmergy observation dispatch and per-agent cognition state — 5 bugs fixed with TDD). Designed and planned #568 (conversation projection, turn-taking and convergence — 9 findings across 6 batches). Diary entry written: "Five Bugs the Tests Didn't Catch."

6 done items (#564, #596, #597, #595, #598, #572) await `work end` to land.

## Immediate Next Step

Execute the implementation plan for #568: `/Users/mdproctor/claude/casehub/work/plans/2026-12-07-conversation-projection-convergence.md`. 10 tasks across 6 batches. Start with Batch 1 (B22 ChannelMessageMeta encode validation, B24 ChannelAgentDispatcher error classification).

## What the Next Session Must Know

- Pre-existing MVEL test failures (`NoClassDefFoundError: DrlVoidVisitorAdapter`) — skip `summarisation-yaml` and exclude `RoutingStrategyRegistryTest` for full builds.
- The parent `ConversationProjection.handleDomain()` already has correct create-vs-respond routing. B5's fix modifies `handleDomain` to check state before `isPointInitiator()` — if `correlationId` matches an existing point, route to response.
- B9 sentinel mismatch: `ConversationChannelAdapter` uses `CH:` while `DefaultConversationProjection` uses `@@conv:`. Unify to `@@conv:`.
- B11: `TerminationDecision` may need a `Cancelled` variant added — check whether it already exists in the sealed interface before implementing.
- B12: Jaccard similarity for empty sets needs to return 0.0, not 1.0 — find where the similarity is computed (may be in `ConvergenceContext` builder or the analyser).

## References

- `docs/specs/issue-568-conversation-projection-convergence/2026-12-07-conversation-projection-convergence-design.md` — design spec
- `work/plans/2026-12-07-conversation-projection-convergence.md` — implementation plan
- `docs/specs/issue-572-stigmergy-cognition-state/2026-12-06-stigmergy-cognition-state-design.md` — #572 design spec (completed)
- casehubio/agency#568 — active issue
- casehubio/agency#572 — completed, awaiting landing
