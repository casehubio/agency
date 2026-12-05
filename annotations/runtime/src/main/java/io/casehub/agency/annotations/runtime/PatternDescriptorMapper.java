package io.casehub.agency.annotations.runtime;

import io.casehub.agency.orchestration.model.AgentModel;
import io.casehub.agency.orchestration.model.AggregationModel;
import io.casehub.agency.orchestration.model.DecompositionModel;
import io.casehub.agency.orchestration.model.PatternModel;
import io.casehub.agency.orchestration.model.RoutingModel;
import io.casehub.agency.orchestration.model.SharedPatternConfig;
import io.casehub.agency.orchestration.model.TerminationModel;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

public class PatternDescriptorMapper {

    private PatternDescriptorMapper() {}

    public static PatternModel map(PatternDescriptor descriptor) {
        var allAgents = descriptor.participants().stream()
                                  .filter(p -> !p.isJudge())
                                  .map(PatternDescriptorMapper::toAgentModel)
                                  .toList();

        var config = new SharedPatternConfig(
                null, null,
                mapRouting(descriptor.attributes()),
                null,
                mapAggregation(descriptor.attributes()),
                null,
                mapDecomposition(descriptor.attributes()),
                null, descriptor.beanName(),
                allAgents, null, descriptor.governance());

        return switch (descriptor.patternType()) {
            case SEQUENCE -> new PatternModel.Sequence(config);
            case PARALLEL -> new PatternModel.Parallel(config);
            case VOTING -> new PatternModel.Voting(config);
            case SUPERVISOR -> new PatternModel.Supervisor(config);
            case DEBATE -> {
                int maxRounds = extractInt(descriptor, "maxRounds", 5);
                @Nullable AgentModel judge = descriptor.participants().stream()
                                                       .filter(PatternDescriptor.AgentParticipant::isJudge)
                                                       .findFirst()
                                                       .map(PatternDescriptorMapper::toAgentModel)
                                                       .orElse(null);
                @Nullable TerminationModel termination = judge != null
                                                         ? new TerminationModel.JudgeConvergence(judge, maxRounds)
                                                         : null;
                var debateConfig = new SharedPatternConfig(
                        config.name(), config.description(),
                        config.routing(), termination,
                        config.aggregation(), config.activation(),
                        config.decomposition(), config.failurePolicy(), config.task(),
                        config.agents(), config.judgment(), config.governance());
                yield new PatternModel.Debate(debateConfig, maxRounds, judge);
            }
            case LOOP -> {
                int maxIterations = extractInt(descriptor, "maxIterations", 10);
                yield new PatternModel.Loop(config, maxIterations, null);
            }
            case CONDITIONAL -> new PatternModel.Conditional(config, List.of(), null);
            case HTN -> new PatternModel.Htn(config, null);
            case SWARM -> new PatternModel.Swarm(config, null);
        };
    }

    private static AgentModel toAgentModel(PatternDescriptor.AgentParticipant participant) {
        String name = (participant.agentId() != null && !participant.agentId().isEmpty())
                      ? participant.agentId() : participant.label();
        if (name == null || name.isEmpty()) {
            throw new IllegalStateException(
                    "Agent participant must have a resolvable name via agentId or name attribute");
        }
        return AgentModel.worker(name);
    }

    private static @Nullable RoutingModel mapRouting(Map<String, Object> attrs) {
        var className = (String) attrs.get("routing");
        if (className == null) {return null;}
        return switch (className) {
            case String s when s.endsWith("SequentialRouting") -> new RoutingModel.Sequential();
            case String s when s.endsWith("RoundRobinRouting") -> new RoutingModel.RoundRobin();
            case String s when s.endsWith("FirstMatchRouting") -> new RoutingModel.FirstMatch(null);
            case String s when s.endsWith("SelectAllRouting") -> new RoutingModel.SelectAll();
            case String s when s.endsWith("LlmSelectedRouting") -> new RoutingModel.LlmSelected(null);
            default -> throw new IllegalStateException("Unknown routing class: " + className);
        };
    }

    private static @Nullable AggregationModel mapAggregation(Map<String, Object> attrs) {
        var className = (String) attrs.getOrDefault("aggregation", attrs.get("strategy"));
        if (className == null) {return null;}
        return switch (className) {
            case String s when s.endsWith("PassThrough") -> new AggregationModel.PassThrough();
            case String s when s.endsWith("CollectAll") -> new AggregationModel.CollectAll();
            case String s when s.endsWith("MajorityVote") -> new AggregationModel.MajorityVote();
            default -> throw new IllegalStateException("Unknown aggregation class: " + className);
        };
    }

    private static @Nullable DecompositionModel mapDecomposition(Map<String, Object> attrs) {
        var className = (String) attrs.get("decomposition");
        if (className == null) {return null;}
        return switch (className) {
            case String s when s.endsWith("IdentityDecomposition") -> new DecompositionModel.Identity();
            case String s when s.endsWith("StaticDecomposition") -> new DecompositionModel.Static(List.of());
            default -> throw new IllegalStateException("Unknown decomposition class: " + className);
        };
    }

    private static int extractInt(PatternDescriptor descriptor, String key, int defaultValue) {
        var value = descriptor.attributes().get(key);
        if (value instanceof Number n) {return n.intValue();}
        return defaultValue;
    }
}
