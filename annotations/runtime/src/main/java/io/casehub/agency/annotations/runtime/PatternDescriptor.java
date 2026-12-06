package io.casehub.agency.annotations.runtime;

import io.casehub.agency.orchestration.execution.PatternType;
import io.casehub.agency.orchestration.model.GovernanceModel;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

public record PatternDescriptor(
        PatternType patternType,
        Map<String, Object> attributes,
        List<AgentParticipant> participants,
        String beanName,
        @Nullable GovernanceModel governance,
        String declaringClassName,
        List<CustomizerInfo> customizers
) {
    public PatternDescriptor(PatternType patternType, Map<String, Object> attributes,
                             List<AgentParticipant> participants, String beanName,
                             @Nullable GovernanceModel governance) {
        this(patternType, attributes, participants, beanName, governance, "", List.of());
    }

    public record AgentParticipant(
            String label,
            String role,
            String systemPrompt,
            String agentId,
            boolean isJudge
    ) {}

    public record CustomizerInfo(
            String declaringClass,
            String methodName,
            List<String> cdiParameterTypes
    ) {}
}
