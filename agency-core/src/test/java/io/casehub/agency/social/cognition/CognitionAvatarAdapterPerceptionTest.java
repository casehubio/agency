package io.casehub.agency.social.cognition;

import io.casehub.agency.speech.SpeechPromptAssembler;
import io.casehub.eidos.api.AssembledPrompt;
import io.casehub.neocortex.cognition.core.CognitionCore;
import io.casehub.neocortex.cognition.prompt.CognitionPromptRenderer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CognitionAvatarAdapterPerceptionTest {

    private final CognitionCore core = mock(CognitionCore.class);
    private final CognitionAvatarAdapter adapter = new CognitionAvatarAdapter(core, null, null);

    @Test
    void whatWasSaidReachesTheCoreAsAnObservationFromTheSpeaker() {
        adapter.perceive("agent-1", "tenant-1", "bob", "You never listen to me.");

        verify(core).tick(eq("agent-1"), eq("tenant-1"), isNull(), any(),
                          eq("You never listen to me."), eq("bob"), isNull());
    }

    @Test
    void anUnknownSpeakerIsStillPerceived() {
        adapter.perceive("agent-1", "tenant-1", null, "Hello?");

        verify(core).tick(eq("agent-1"), eq("tenant-1"), isNull(), any(), eq("Hello?"), isNull(), isNull());
    }

    @Test
    void thePromptUsesThisAgentsSectionsAsTheyStandWhenItIsAssembled() {
        CognitionPromptRenderer mine = ctx -> "MINE for " + ctx.agentId();
        when(core.promptSections("agent-1", "tenant-1")).thenReturn(List.of(mine));
        SpeechPromptAssembler base = (userMessage, history) -> new AssembledPrompt("BASE", userMessage, null);

        var wrapped = adapter.wrapAssembler(base, "agent-1", "tenant-1", () -> "bob");
        // Nothing is read until a prompt is assembled.
        verify(core, never()).promptSections("agent-1", "tenant-1");

        var prompt = wrapped.assemble("hi", List.of());

        assertThat(prompt.systemPrompt()).startsWith("BASE").contains("MINE for agent-1");
        verify(core, never()).promptSections();
        assertThat(Set.of(prompt.userMessage())).containsExactly("hi");
    }
}
