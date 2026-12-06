package io.casehub.agency.social.cognition;

import io.casehub.eidos.api.AgentRegistry;
import io.casehub.neocortex.cognition.core.CognitionCore;
import io.casehub.neocortex.cognition.goal.CognitiveGoalConfig;
import io.casehub.neocortex.cognition.goal.CognitiveGoalOrchestrator;
import io.casehub.neocortex.cognition.goal.GoalProposalOrchestrator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CognitionAvatarAdapterBuilderTest {

    @Test
    void buildsAdapterWithRequiredDepsOnly() {
        var core = mock(CognitionCore.class);
        var adapter = new CognitionAvatarAdapterBuilder(core).build();
        assertThat(adapter).isNotNull();
    }

    @Test
    void buildsAdapterWithAllOptionalDeps() {
        var core = mock(CognitionCore.class);
        var registry = mock(AgentRegistry.class);
        var cgo = mock(CognitiveGoalOrchestrator.class);
        var goalProposal = mock(GoalProposalOrchestrator.class);
        var goalConfig = CognitiveGoalConfig.defaults();

        var adapter = new CognitionAvatarAdapterBuilder(core)
                .agentRegistry(registry)
                .cognitiveGoals(cgo, goalProposal, goalConfig)
                .build();
        assertThat(adapter).isNotNull();
        verify(core).chainSectionCustomizer(any());
    }

    @Test
    void skipsSectionCustomizerWhenNoCognitiveGoals() {
        var core = mock(CognitionCore.class);
        new CognitionAvatarAdapterBuilder(core).build();
        verify(core, never()).chainSectionCustomizer(any());
    }

    @Test
    void buildsAdapterWithEvolutionAdapter() {
        var core = mock(CognitionCore.class);
        var adapter = new CognitionAvatarAdapterBuilder(core)
                .evolutionAdapter(mock(io.casehub.agency.social.cognition.evolution.CognitiveEvolutionAdapter.class))
                .build();
        assertThat(adapter).isNotNull();
    }

    @Test
    void rejectsNullCore() {
        assertThatThrownBy(() -> new CognitionAvatarAdapterBuilder(null))
                .isInstanceOf(NullPointerException.class);
    }
}
