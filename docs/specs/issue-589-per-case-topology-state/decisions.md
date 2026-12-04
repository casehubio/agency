# Decisions — issue-589-per-case-topology-state

## D1: Per-case state extraction approach

**Choice:** `configure()` returns a `TopologyRuntime` that wraps `CoordinationPlan` and owns per-case mutable state. The topology instance becomes a stateless factory.
**Alternatives:**
- Per-case state keyed by caseId in ConcurrentHashMaps inside the topology — adds lifecycle management complexity and forces caseId parameters on every callback
- Extend `CoordinationPlan` with runtime state — mixes planning and runtime concerns in one type
**Rationale:** The topology is already a factory (`configure()` creates per-case plans). Extracting runtime state into the returned object makes the existing pattern explicit. Callers already hold the `CoordinationPlan` from `configure()` — holding a `TopologyRuntime` instead is a natural extension.
**Trade-offs:** Callers in the engine must change from `topology.onFeedback(fb)` to `runtime.onFeedback(fb)`. `onFeedback()`, `onSwarmEvent()`, and `onDegradation()` move from the topology interface to the runtime.
**Sources:** CoordinationTopology.java:9-24, CentralisedTopology.java:57-162, HiveTopology.java:46-84, issue #589
**Exploration:** quick
**Status:** captured
