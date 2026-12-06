package io.casehub.agency.social.cognition;

import io.casehub.agency.social.cognition.evolution.CognitiveEvolutionAdapter;
import io.casehub.eidos.api.AgentRegistry;
import io.casehub.neocortex.cognition.core.CognitionCore;
import io.casehub.neocortex.cognition.goal.CognitiveGoalConfig;
import io.casehub.neocortex.cognition.goal.CognitiveGoalOrchestrator;
import io.casehub.neocortex.cognition.goal.GoalProposalOrchestrator;
import io.casehub.neocortex.cognition.prompt.EmergentGoalPromptSection;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Objects;

public final class CognitionAvatarAdapterBuilder {

    private final CognitionCore core;
    private @Nullable AgentRegistry agentRegistry;
    private @Nullable CognitiveGoalOrchestrator cognitiveGoals;
    private @Nullable GoalProposalOrchestrator goalProposal;
    private @Nullable CognitiveGoalConfig goalConfig;
    private @Nullable CognitiveEvolutionAdapter evolutionAdapter;

    public CognitionAvatarAdapterBuilder(CognitionCore core) {
        this.core = Objects.requireNonNull(core);
    }

    public CognitionAvatarAdapterBuilder agentRegistry(@Nullable AgentRegistry agentRegistry) {
        this.agentRegistry = agentRegistry;
        return this;
    }

    public CognitionAvatarAdapterBuilder cognitiveGoals(
            @Nullable CognitiveGoalOrchestrator cgo,
            @Nullable GoalProposalOrchestrator goalProposal,
            @Nullable CognitiveGoalConfig goalConfig) {
        this.cognitiveGoals = cgo;
        this.goalProposal = goalProposal;
        this.goalConfig = goalConfig;
        return this;
    }

    public CognitionAvatarAdapterBuilder evolutionAdapter(@Nullable CognitiveEvolutionAdapter adapter) {
        this.evolutionAdapter = adapter;
        return this;
    }

    public CognitionAvatarAdapter build() {
        if (cognitiveGoals != null && goalConfig != null) {
            var cgo = cognitiveGoals;
            var gp = goalProposal;
            var gc = goalConfig;
            core.chainSectionCustomizer(sections -> {
                var result = new ArrayList<>(sections);
                for (int i = 0; i < result.size(); i++) {
                    if (result.get(i) instanceof EmergentGoalPromptSection) {
                        result.set(i, new EmergentGoalPromptSection(gp, cgo, gc));
                        return result;
                    }
                }
                result.add(new EmergentGoalPromptSection(gp, cgo, gc));
                return result;
            });
        }
        return new CognitionAvatarAdapter(core, agentRegistry, cognitiveGoals, evolutionAdapter);
    }
}
