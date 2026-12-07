package io.casehub.agency.governance.routing.agent;

import io.casehub.api.spi.routing.AgentCandidate;
import io.casehub.api.spi.routing.AgentRoutingContext;
import io.casehub.api.spi.routing.ExperiencePlanStep;
import io.casehub.api.spi.routing.RetrievedExperience;
import io.casehub.api.spi.routing.RoutingSignal;
import io.casehub.api.spi.routing.RoutingSignalProvider;
import org.jspecify.annotations.Nullable;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class PredecessorAnalyser implements RoutingSignalProvider {

    private final CbrCaseOutcomeWeights caseOutcomeWeights;

    public PredecessorAnalyser(CbrCaseOutcomeWeights caseOutcomeWeights) {
        this.caseOutcomeWeights = caseOutcomeWeights;
    }

    @Override
    public String id() {
        return "predecessor";
    }

    @Override
    public @Nullable RoutingSignal evaluate(AgentRoutingContext context, List<AgentCandidate> eligible) {
        var caseContext     = context.caseContext();
        var predecessorNode = caseContext != null ? caseContext.path("_routing").path("predecessor") : null;
        if (predecessorNode == null || predecessorNode.isMissingNode()
            || !predecessorNode.has("capabilityName") || !predecessorNode.has("workerName")) {
            return null;
        }

        String predCapability = predecessorNode.get("capabilityName").asText();
        String predWorker     = predecessorNode.get("workerName").asText();

        List<RetrievedExperience> experiences = context.experiences();
        if (experiences == null || experiences.isEmpty()) {
            return null;
        }

        Set<String> eligibleIds =
                eligible.stream().map(AgentCandidate::workerId).collect(Collectors.toSet());
        Map<String, Double>   weights     = caseOutcomeWeights.weights();
        Map<String, double[]> workerStats = new HashMap<>();

        for (var exp : experiences) {
            if (exp.planTrace().size() < 2) {
                continue;
            }
            double relevance = Math.max(0.0, exp.similarityScore());
            if (relevance == 0.0) {
                continue;
            }
            double caseWeight = CaseOutcomes.weightOf(weights, exp.outcome());
            if (caseWeight == 0.0) {
                continue;
            }

            List<ExperiencePlanStep> sorted = exp.planTrace().stream()
                                                 .sorted(Comparator.comparingInt(ExperiencePlanStep::priority))
                                                 .toList();

            for (int i = 1; i < sorted.size(); i++) {
                ExperiencePlanStep step = sorted.get(i);
                if (!context.capabilityName().equals(step.capabilityName())
                    || step.workerName() == null
                    || !eligibleIds.contains(step.workerName())) {
                    continue;
                }

                ExperiencePlanStep predecessor = sorted.get(i - 1);
                if (!predCapability.equals(predecessor.capabilityName())
                    || !predWorker.equals(predecessor.workerName())) {
                    continue;
                }

                var stats = workerStats.computeIfAbsent(step.workerName(), k -> new double[]{0.0, 0.0});
                stats[0] += caseWeight * relevance;
                stats[1] += relevance;
            }
        }

        if (workerStats.isEmpty()) {
            return null;
        }

        Map<String, RoutingSignal.CandidateSignal> candidates = new HashMap<>();
        for (var entry : workerStats.entrySet()) {
            double evidenceMass = entry.getValue()[1];
            if (evidenceMass > 0.0) {
                double score = entry.getValue()[0] / evidenceMass;
                candidates.put(entry.getKey(),
                               new RoutingSignal.CandidateSignal.Score(score,
                                                                       "predecessor analysis (after " + predCapability + ":" + predWorker + ")"));
            }
        }

        return candidates.isEmpty() ? null : new RoutingSignal(candidates);
    }
}
