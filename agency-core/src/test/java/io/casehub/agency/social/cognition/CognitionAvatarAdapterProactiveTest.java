package io.casehub.agency.social.cognition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.casehub.eidos.api.AgentDescriptor;
import io.casehub.eidos.api.AgentRegistry;
import io.casehub.neocortex.cognition.core.CognitionConfig;
import io.casehub.neocortex.cognition.core.CognitionCore;
import io.casehub.neocortex.cognition.innerlife.InnerLifeOrchestrator;
import io.casehub.neocortex.cognition.innerlife.InnerLifeTick;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CognitionAvatarAdapterProactiveTest {

    private final CognitionCore core = mock(CognitionCore.class);
    private final InnerLifeOrchestrator innerLife = mock(InnerLifeOrchestrator.class);
    private final AgentRegistry registry = mock(AgentRegistry.class);
    private final AgentDescriptor descriptor = mock(AgentDescriptor.class);

    private CognitionAvatarAdapter adapter;

    @BeforeEach
    void setUp() {
        when(core.config()).thenReturn(CognitionConfig.all());
        when(core.innerLife()).thenReturn(innerLife);
        when(registry.findById("agent-1", "tenant-1")).thenReturn(Optional.of(descriptor));
        adapter = new CognitionAvatarAdapter(core, registry, null);
    }

    private void innerLifeReturns(InnerLifeTick tick) {
        when(innerLife.tick(any(), eq("lobby"), anyList())).thenReturn(tick);
    }

    @Test
    void initiatedTickSpeaksItsContentOnly() {
        innerLifeReturns(new InnerLifeTick.Initiated("Shall we look at the report?", "voice", 0.8));

        assertThat(adapter.evaluateProactive("agent-1", "tenant-1", "lobby"))
                .isEqualTo("Shall we look at the report?");
    }

    @Test
    void silentTickSpeaksNothing() {
        innerLifeReturns(new InnerLifeTick.Silent("nothing to add"));

        assertThat(adapter.evaluateProactive("agent-1", "tenant-1", "lobby")).isNull();
    }

    @Test
    void nonVerbalTickSpeaksNothing() {
        innerLifeReturns(new InnerLifeTick.NonVerbal("nod", 0.6));

        assertThat(adapter.evaluateProactive("agent-1", "tenant-1", "lobby")).isNull();
    }

    @Test
    void unknownAgentSpeaksNothing() {
        when(registry.findById("agent-2", "tenant-1")).thenReturn(Optional.empty());

        assertThat(adapter.evaluateProactive("agent-2", "tenant-1", "lobby")).isNull();
    }
}
