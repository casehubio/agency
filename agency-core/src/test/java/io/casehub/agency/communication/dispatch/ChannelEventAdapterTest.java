package io.casehub.agency.communication.dispatch;

import io.casehub.agency.summarisation.EventLevel;
import io.casehub.agency.summarisation.EventStreamBus;
import io.casehub.agency.summarisation.LevelEvent;
import io.casehub.qhorus.api.gateway.MessageObserver;
import io.casehub.qhorus.api.gateway.MessageReceivedEvent;
import io.casehub.qhorus.api.message.MessageType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static io.casehub.agency.communication.dispatch.TestMessages.received;
import static org.assertj.core.api.Assertions.assertThat;

class ChannelEventAdapterTest {

    private static final EventLevel LEVEL = new EventLevel("channel", 1);
    private static final UUID CHANNEL_ID = UUID.randomUUID();

    private MessageReceivedEvent event(MessageType type, String content,
                                       String correlationId, String sender) {
        return received(CHANNEL_ID, type, content, correlationId, sender);
    }

    @Test
    void onMessage_extractorCalled_eventPublished() {
        var bus = new EventStreamBus<String>();
        var adapter = new ChannelEventAdapter<>(e -> e.content(), LEVEL, bus);

        List<LevelEvent<String>> received = new ArrayList<>();
        bus.subscribe(s -> true, received::add);

        adapter.onMessage(event(MessageType.STATUS, "hello", null, "agent-1"));

        assertThat(received).hasSize(1);
        assertThat(received.get(0).payload()).isEqualTo("hello");
    }

    @Test
    void onMessage_timestampFromOccurredAt() {
        var bus = new EventStreamBus<String>();
        var adapter = new ChannelEventAdapter<>(e -> e.content(), LEVEL, bus);

        List<LevelEvent<String>> received = new ArrayList<>();
        bus.subscribe(s -> true, received::add);

        adapter.onMessage(event(MessageType.STATUS, "hello", null, "agent-1"));

        assertThat(received.get(0).timestamp()).isEqualTo(42_000L);
    }

    @Test
    void onMessage_levelSetCorrectly() {
        var level = new EventLevel("classified", 2);
        var bus = new EventStreamBus<String>();
        var adapter = new ChannelEventAdapter<>(e -> e.content(), level, bus);

        List<LevelEvent<String>> received = new ArrayList<>();
        bus.subscribe(s -> true, received::add);

        adapter.onMessage(event(MessageType.STATUS, "hello", null, "agent-1"));

        assertThat(received.get(0).level()).isEqualTo(level);
    }

    @Test
    void onMessage_extractorReturnsNull_noEventPublished() {
        var bus = new EventStreamBus<String>();
        var adapter = new ChannelEventAdapter<>(e -> null, LEVEL, bus);

        List<LevelEvent<String>> received = new ArrayList<>();
        bus.subscribe(s -> true, received::add);

        adapter.onMessage(event(MessageType.STATUS, "hello", null, "agent-1"));

        assertThat(received).isEmpty();
    }

    @Test
    void onMessage_eventTypeWithNullContent_handledByExtractor() {
        var bus = new EventStreamBus<String>();
        var adapter = new ChannelEventAdapter<>(
            e -> e.messageType() == MessageType.EVENT ? null : e.content(),
            LEVEL, bus);

        List<LevelEvent<String>> received = new ArrayList<>();
        bus.subscribe(s -> true, received::add);

        adapter.onMessage(event(MessageType.EVENT, null, null, "system"));

        assertThat(received).as("EVENT with null content filtered").isEmpty();
    }

    @Test
    void onMessage_extractorThrows_eventDroppedSilently() {
        var bus = new EventStreamBus<String>();
        var adapter = new ChannelEventAdapter<>(
            e -> { throw new RuntimeException("parse error"); },
            LEVEL, bus);

        List<LevelEvent<String>> received = new ArrayList<>();
        bus.subscribe(s -> true, received::add);

        adapter.onMessage(event(MessageType.STATUS, "hello", null, "agent-1"));

        assertThat(received).as("exception caught, event dropped").isEmpty();
    }

    @Test
    void channels_threeArgConstructor_returnsEmptySet() {
        var adapter = new ChannelEventAdapter<>(e -> e.content(), LEVEL,
            new EventStreamBus<>());
        assertThat(adapter.channels()).isEmpty();
    }

    @Test
    void channels_fourArgConstructor_returnsSpecifiedChannels() {
        var adapter = new ChannelEventAdapter<>(e -> e.content(), LEVEL,
            new EventStreamBus<>(), Set.of("channel-a", "channel-b"));
        assertThat(adapter.channels()).containsExactlyInAnyOrder("channel-a", "channel-b");
    }

    @Test
    void scope_returnsLocal() {
        var adapter = new ChannelEventAdapter<>(e -> e.content(), LEVEL,
            new EventStreamBus<>());
        assertThat(adapter.scope()).isEqualTo(MessageObserver.Scope.LOCAL);
    }

    @Test
    void onMessage_tenancyIdPropagated() {
        var bus     = new EventStreamBus<String>();
        var adapter = new ChannelEventAdapter<>(e -> e.content(), LEVEL, bus);

        List<LevelEvent<String>> received = new ArrayList<>();
        bus.subscribe(s -> true, received::add);

        adapter.onMessage(event(MessageType.STATUS, "hello", null, "agent-1"));

        assertThat(received).hasSize(1);
        assertThat(received.get(0).tenancyId()).isEqualTo("tenant-1");
    }

    @Test
    void onMessage_nullOccurredAt_usesCurrentTime() {
        var bus     = new EventStreamBus<String>();
        var adapter = new ChannelEventAdapter<>(e -> e.content(), LEVEL, bus);

        List<LevelEvent<String>> received = new ArrayList<>();
        bus.subscribe(s -> true, received::add);

        var mockEvent = org.mockito.Mockito.mock(MessageReceivedEvent.class);
        org.mockito.Mockito.when(mockEvent.content()).thenReturn("hello");
        org.mockito.Mockito.when(mockEvent.occurredAt()).thenReturn(null);
        org.mockito.Mockito.when(mockEvent.tenancyId()).thenReturn("tenant-1");
        org.mockito.Mockito.when(mockEvent.channelName()).thenReturn("test-channel");
        org.mockito.Mockito.when(mockEvent.messageType()).thenReturn(MessageType.STATUS);

        long before = System.currentTimeMillis();
        adapter.onMessage(mockEvent);
        long after = System.currentTimeMillis();

        assertThat(received).hasSize(1);
        assertThat(received.get(0).timestamp()).isBetween(before, after);
    }


}
