# Per-Case Topology State Extraction

**Issue:** casehubio/agency#589
**Parent:** casehubio/agency#571 (swarm/topology/multi-swarm audit)

## Problem

All six `CoordinationTopology` implementations store per-case state in mutable instance fields that `configure()` overwrites. A second case's `configure()` call destroys the first case's loops, cascade handlers, and token accounting. This makes topologies unsafe for multi-case use.

## Affected State by Topology

| Topology | Mutable state overwritten by `configure()` |
|---|---|
| CentralisedTopology | `loops`, `cascadeHandler`, `loopEventSink` |
| HiveTopology | `cascadeHandler`, `groupId`, `tenancyId`, `bridgingPolicy`, `bridgedStates`, `patternType` |
| HierarchicalTopology | `loops`, `collapsedLoops`, `cascadeHandler` |
| HybridTopology | `cascadeHandler` |
| GraduatedTopology | `cascadeHandler` (plus `graduationState` mutations) |
| DistributedTopology | `activeLoops` |
| MultiSwarmTopology | 10+ concurrent maps (scorers, gates, beliefs, progress, claims, notifications, completedDomains, completedMembers, pendingConflicts, bus) |

## Design

### New types

```java
public interface TopologyRuntime extends AutoCloseable {
    CoordinationPlan plan();
    void onFeedback(CoordinationFeedback feedback);
    void onDegradation(DegradedEvent event);
    default void close() {}
}

public interface SwarmAwareRuntime extends TopologyRuntime {
    void onSwarmEvent(SwarmCoordinationEvent event);
}
```

### Interface changes

`CoordinationTopology.configure()` changes its return type from `CoordinationPlan` to `TopologyRuntime`:

```java
public interface CoordinationTopology extends TopologyProvider {
    TopologyDescriptor describeTopology(UUID caseId);
    TopologyRuntime configure(TopologyContext context);
    // onFeedback() and onDegradation() removed — now on TopologyRuntime
}

public interface SwarmAwareTopology extends CoordinationTopology {
    // onSwarmEvent() removed — now on SwarmAwareRuntime
}
```

### Per-topology runtime classes

Each topology gets an inner `Runtime` class (non-public) that holds what are currently instance fields:

- `CentralisedTopology.CentralisedRuntime implements SwarmAwareRuntime`
- `HiveTopology.HiveRuntime implements SwarmAwareRuntime`
- `HierarchicalTopology.HierarchicalRuntime implements SwarmAwareRuntime`
- `HybridTopology.HybridRuntime implements TopologyRuntime`
- `GraduatedTopology.GraduatedRuntime implements TopologyRuntime`
- `DistributedTopology.DistributedRuntime implements SwarmAwareRuntime`
- `MultiSwarmTopology.MultiSwarmRuntime implements SwarmAwareRuntime`

The topology constructor keeps only immutable configuration (strategies, policies, agent roles). `configure()` creates a runtime with per-case mutable state.

### Caller migration

Callers in the engine currently do:
```java
CoordinationPlan plan = topology.configure(context);
topology.onFeedback(feedback);
topology.onSwarmEvent(event);
```

After:
```java
TopologyRuntime runtime = topology.configure(context);
CoordinationPlan plan = runtime.plan();
runtime.onFeedback(feedback);
// if (runtime instanceof SwarmAwareRuntime sar) sar.onSwarmEvent(event);
```

### GraduatedTopology special case

`GraduatedTopology` takes `GraduationState` at construction. `GraduationState` is inherently per-case — it must move into the runtime. The topology should take a `Supplier<GraduationState>` or factory, and `configure()` creates a fresh state per case.

### MultiSwarmTopology special case

MultiSwarmTopology has the most state. Its `configure()` currently does very little — most state is built at construction and via `RegistryListener` callbacks. The runtime should own all the concurrent maps. The `RegistryListener` interface calls should delegate to the active runtime.

### Backward compatibility

This is a breaking interface change. No backward-compat shim — the topology interface has no external consumers (pre-release stage). All callers are in agency tests and the engine. Engine callers must be updated in a cross-repo commit.

## Acceptance Criteria

1. Two cases configured on one topology instance keep separate loops, budgets, and token accounting
2. Regression test: two concurrent `configure()` calls produce independent runtimes
3. `mvn --batch-mode install` is green
4. Engine callers updated (cross-repo commit)

## References

- `CoordinationTopology.java:9-24` — current interface
- `CentralisedTopology.java:57,94-182` — example of per-case state in instance fields
- `HiveTopology.java:46-84` — groupId/tenancyId/bridgingPolicy overwrite
- `MultiSwarmTopology.java:45-88` — extensive per-instance concurrent state
- casehubio/agency#571 — parent audit issue
- casehubio/agency#584 — GraduationState fixes (prior work)
