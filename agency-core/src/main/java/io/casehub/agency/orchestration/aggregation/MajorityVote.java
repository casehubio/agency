package io.casehub.agency.orchestration.aggregation;

import io.casehub.agency.core.AgentResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MajorityVote<T> implements AggregationStrategy<T> {

    @Override
    public AggregationResult aggregate(List<AgentResult> results,
                                       AggregationContext<T> context) {
        var validResults = results.stream()
                                  .filter(r -> r.status() != AgentResult.AgentResultStatus.FAILURE)
                                  .toList();
        if (validResults.isEmpty()) {
            return new AggregationResult.Deadlocked("All agents failed");
        }

        var counts = new LinkedHashMap<Object, Integer>();
        for (var r : validResults) {
            counts.merge(r.output(), 1, Integer::sum);
        }
        int maxCount = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        if (maxCount * 2 <= validResults.size()) {
            var tied = counts.entrySet().stream()
                             .filter(e -> e.getValue() == maxCount)
                             .map(Map.Entry::getKey)
                             .toList();
            return new AggregationResult.Deadlocked(
                    "No majority: " + tied.size() + " outputs with "
                    + maxCount + " of " + validResults.size() + " votes");
        }
        var winner = counts.entrySet().stream()
                           .filter(e -> e.getValue() == maxCount)
                           .map(Map.Entry::getKey)
                           .findFirst()
                           .orElseThrow();
        return new AggregationResult.Resolved(winner);
    }
}
