package io.casehub.agency.deliberation.protocol;

import io.casehub.qhorus.api.channel.ChannelProjector;
import io.casehub.qhorus.api.spi.ChannelProjection;
import io.casehub.qhorus.api.spi.ProjectionResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
@ExtendWith(MockitoExtension.class)
class CachingChannelProjectorTest {

    @Mock ChannelProjector projector;
    @Mock ChannelProjection<String> projection;

    @Test
    void firstCall_fullScan() {
        var channelId = UUID.randomUUID();
        var result = mock(ProjectionResult.class);
        when(result.state()).thenReturn("state1");
        when(projector.project(eq(channelId), any(ChannelProjection.class))).thenReturn(result);

        var caching = new CachingChannelProjector<String>(projector);
        var participants = Set.of("a", "b");
        var state = caching.project(channelId, projection, participants::equals, participants);

        assertThat(state).isEqualTo("state1");
        verify(projector).project(eq(channelId), any(ChannelProjection.class));
    }

    @Test
    void secondCall_sameParticipants_incremental() {
        var channelId = UUID.randomUUID();
        var result1 = mock(ProjectionResult.class);
        var result2 = mock(ProjectionResult.class);
        when(result1.state()).thenReturn("state1");
        when(result2.state()).thenReturn("state2");
        when(projector.project(eq(channelId), any(ChannelProjection.class))).thenReturn(result1);
        when(projector.project(eq(channelId), any(ChannelProjection.class), eq(result1))).thenReturn(result2);

        var caching = new CachingChannelProjector<String>(projector);
        var participants = Set.of("a", "b");
        caching.project(channelId, projection, participants::equals, participants);
        var state = caching.project(channelId, projection, participants::equals, participants);

        assertThat(state).isEqualTo("state2");
        verify(projector).project(eq(channelId), any(ChannelProjection.class), eq(result1));
    }

    @Test
    void participantsChange_fullScan() {
        var channelId = UUID.randomUUID();
        var result1 = mock(ProjectionResult.class);
        var result2 = mock(ProjectionResult.class);
        when(result1.state()).thenReturn("state1");
        when(result2.state()).thenReturn("state2");
        when(projector.project(eq(channelId), any(ChannelProjection.class)))
                .thenReturn(result1).thenReturn(result2);

        var caching = new CachingChannelProjector<String>(projector);
        caching.project(channelId, projection, Set.of("a", "b")::equals, Set.of("a", "b"));

        var newParticipants = Set.of("a", "b", "c");
        var state = caching.project(channelId, projection, newParticipants::equals, newParticipants);

        assertThat(state).isEqualTo("state2");
        verify(projector, times(2)).project(eq(channelId), any(ChannelProjection.class));
    }

    @Test
    void evict_nextCall_fullScan() {
        var channelId = UUID.randomUUID();
        var result1 = mock(ProjectionResult.class);
        var result2 = mock(ProjectionResult.class);
        when(result1.state()).thenReturn("state1");
        when(result2.state()).thenReturn("state2");
        when(projector.project(eq(channelId), any(ChannelProjection.class)))
                .thenReturn(result1).thenReturn(result2);

        var caching = new CachingChannelProjector<String>(projector);
        var participants = Set.of("a", "b");
        caching.project(channelId, projection, participants::equals, participants);
        caching.evict(channelId);
        var state = caching.project(channelId, projection, participants::equals, participants);

        assertThat(state).isEqualTo("state2");
        verify(projector, times(2)).project(eq(channelId), any(ChannelProjection.class));
        verify(projector, never()).project(eq(channelId), any(ChannelProjection.class),
                any(ProjectionResult.class));
    }

    @Test
    void cachingDisabled_alwaysFullScan() {
        var channelId = UUID.randomUUID();
        var result1 = mock(ProjectionResult.class);
        var result2 = mock(ProjectionResult.class);
        when(result1.state()).thenReturn("state1");
        when(result2.state()).thenReturn("state2");
        when(projector.project(eq(channelId), any(ChannelProjection.class)))
                .thenReturn(result1).thenReturn(result2);

        var caching = CachingChannelProjector.<String>disabled(projector);
        var participants = Set.of("a", "b");
        caching.project(channelId, projection, participants::equals, participants);
        var state = caching.project(channelId, projection, participants::equals, participants);

        assertThat(state).isEqualTo("state2");
        verify(projector, times(2)).project(eq(channelId), any(ChannelProjection.class));
        verify(projector, never()).project(eq(channelId), any(ChannelProjection.class),
                any(ProjectionResult.class));
    }
}
