package io.casehub.agency.annotations.runtime;

import io.casehub.agency.orchestration.model.AgentModel;
import io.casehub.agency.orchestration.model.PatternModel;
import io.casehub.agency.orchestration.model.SharedPatternConfig;
import org.jspecify.annotations.Nullable;

import java.util.List;

public class PatternDescriptorMapper {

    private PatternDescriptorMapper() {}

    public static PatternModel map(PatternDescriptor descriptor) {
        var allAgents = descriptor.participants().stream()
            .filter(p -> !p.isJudge())
            .map(PatternDescriptorMapper::toAgentModel)
            .toList();

        var config = new SharedPatternConfig(
            null, null, null, null, null, null, null, null, null,
            allAgents, null, null);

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
                yield new PatternModel.Debate(config, maxRounds, judge);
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
        String name = participant.agentId() != null ? participant.agentId() : participant.label();
        return AgentModel.worker(name);
    }

    private static int extractInt(PatternDescriptor descriptor, String key, int defaultValue) {
        var value = descriptor.attributes().get(key);
        if (value instanceof Number n) return n.intValue();
        return defaultValue;
    }
}
