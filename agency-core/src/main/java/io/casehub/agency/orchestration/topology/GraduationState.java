package io.casehub.agency.orchestration.topology;

import io.casehub.api.model.coordination.DecisionScope;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class GraduationState {

    private final Object lock = new Object();
    private final Map<String, DecisionScope> agentScopes;
    private final Map<String, List<FeedbackSignal>> recentSignals;
    private final int windowSize;
    private final Map<String, DecisionScope> scopeFloors = new ConcurrentHashMap<>();
    private final Map<String, Integer> lastDowngradeIndex = new ConcurrentHashMap<>();
    private final Map<String, Integer> totalSignalCount = new ConcurrentHashMap<>();

    public GraduationState(Map<String, DecisionScope> initialScopes, int windowSize) {
        this.agentScopes = new ConcurrentHashMap<>(initialScopes);
        this.recentSignals = new ConcurrentHashMap<>();
        this.windowSize = windowSize;
    }

    public DecisionScope scopeFor(String agentId) {
        return agentScopes.getOrDefault(agentId, DecisionScope.STIMULUS_DRIVEN);
    }

    public void forceScope(String agentId, DecisionScope scope) {
        scopeFloors.put(agentId, scope);
        agentScopes.put(agentId, scope);
    }

    public void recordFeedback(String agentId, FeedbackSignal signal) {
        synchronized (lock) {
            var signals = recentSignals.computeIfAbsent(agentId, k -> new ArrayList<>());
            signals.add(signal);
            totalSignalCount.merge(agentId, 1, Integer::sum);
            trimToWindow(signals);
            adjustScope(agentId);
        }
    }

    private void trimToWindow(List<FeedbackSignal> signals) {
        if (signals.size() > windowSize) {
            signals.subList(0, signals.size() - windowSize).clear();
        }
    }

    int signalCount(String agentId) {
        synchronized (lock) {
            var signals = recentSignals.get(agentId);
            return signals != null ? signals.size() : 0;
        }
    }

    private void adjustScope(String agentId) {
        var signals = recentSignals.getOrDefault(agentId, List.of());

        if (signals.stream().anyMatch(s -> s == FeedbackSignal.SCOPE_VIOLATION)) {
            int total = totalSignalCount.getOrDefault(agentId, 0);
            int lastDown = lastDowngradeIndex.getOrDefault(agentId, -windowSize);
            if (total - lastDown < windowSize / 2) {
                return;
            }
            downgrade(agentId);
            lastDowngradeIndex.put(agentId, total);
            recentSignals.put(agentId, new ArrayList<>());
            return;
        }

        long successes = signals.stream().filter(s -> s == FeedbackSignal.SUCCESS).count();
        long failures = signals.stream().filter(s -> s == FeedbackSignal.FAILURE).count();

        if (successes >= windowSize * 0.8) {
            upgrade(agentId);
        } else if (failures >= windowSize * 0.5) {
            downgrade(agentId);
        }
    }

    public void upgrade(String agentId) {
        agentScopes.compute(agentId, (id, scope) ->
            switch (scope != null ? scope : DecisionScope.STIMULUS_DRIVEN) {
                case STIMULUS_DRIVEN -> DecisionScope.TASK_ADAPTATION;
                case TASK_ADAPTATION -> DecisionScope.FULL_AUTONOMY;
                case FULL_AUTONOMY -> DecisionScope.FULL_AUTONOMY;
            });
    }

    public void downgrade(String agentId) {
        agentScopes.compute(agentId, (id, scope) -> {
            var downgraded = switch (scope != null ? scope : DecisionScope.STIMULUS_DRIVEN) {
                case FULL_AUTONOMY -> DecisionScope.TASK_ADAPTATION;
                case TASK_ADAPTATION -> DecisionScope.STIMULUS_DRIVEN;
                case STIMULUS_DRIVEN -> DecisionScope.STIMULUS_DRIVEN;
            };
            var floor = scopeFloors.get(agentId);
            if (floor != null && downgraded.ordinal() < floor.ordinal()) {
                return floor;
            }
            return downgraded;
        });
    }
}
