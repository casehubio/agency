package io.casehub.agency.orchestration.multiswarm;

import static org.assertj.core.api.Assertions.assertThat;

import io.casehub.api.model.stigmergy.SwarmProgress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CoordinationBusTest {

    CoordinationBus<MultiSwarmSignal> bus;

    @BeforeEach
    void setUp() {
        bus = new CoordinationBus<>(10);
    }

    @Test
    void publish_delivers_to_matching_subscribers() throws InterruptedException {
        var received = new ArrayList<MultiSwarmSignal>();
        var latch = new CountDownLatch(1);
        bus.subscribe(s -> s.domainTags().contains("analysis"), s -> {
            received.add(s);
            latch.countDown();
        });
        var signal = new MultiSwarmSignal.Progress(UUID.randomUUID(), Set.of("analysis"),
                System.currentTimeMillis(), new SwarmProgress(0.5, 0.5, 0.5, Instant.now()));
        bus.publish(signal);
        assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(received).hasSize(1);
    }

    @Test
    void non_matching_subscribers_not_notified() throws InterruptedException {
        var received = new ArrayList<MultiSwarmSignal>();
        bus.subscribe(s -> s.domainTags().contains("remediation"), received::add);
        var signal = new MultiSwarmSignal.Progress(UUID.randomUUID(), Set.of("analysis"),
                System.currentTimeMillis(), new SwarmProgress(0.5, 0.5, 0.5, Instant.now()));
        bus.publish(signal);
        Thread.sleep(100);
        assertThat(received).isEmpty();
    }

    @Test
    void subscription_cancel_stops_delivery() throws InterruptedException {
        var received = new ArrayList<MultiSwarmSignal>();
        var subscription = bus.subscribe(s -> true, received::add);
        subscription.cancel();
        bus.publish(new MultiSwarmSignal.Progress(UUID.randomUUID(), Set.of(),
                System.currentTimeMillis(), new SwarmProgress(0.5, 0.5, 0.5, Instant.now())));
        Thread.sleep(100);
        assertThat(received).isEmpty();
    }

    @Test
    void subscribe_after_close_throws() {
        bus.close();
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                bus.subscribe(s -> true, s -> {}))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void replayBuffer_returns_recent_signals() {
        for (int i = 0; i < 5; i++) {
            bus.publish(new MultiSwarmSignal.Progress(UUID.randomUUID(), Set.of("d" + i),
                    System.currentTimeMillis(), new SwarmProgress(0.5, 0.5, 0.5, Instant.now())));
        }
        assertThat(bus.replayBuffer()).hasSize(5);
    }

    @Test
    void replayBuffer_bounded_by_capacity() {
        var smallBus = new CoordinationBus<MultiSwarmSignal>(3);
        for (int i = 0; i < 5; i++) {
            smallBus.publish(new MultiSwarmSignal.Progress(UUID.randomUUID(), Set.of("d" + i),
                    System.currentTimeMillis(), new SwarmProgress(0.5, 0.5, 0.5, Instant.now())));
        }
        assertThat(smallBus.replayBuffer()).hasSize(3);
    }

    @Test
    void subscriber_exception_does_not_prevent_other_subscribers() throws InterruptedException {
        var received = new ArrayList<MultiSwarmSignal>();
        var latch = new CountDownLatch(1);
        bus.subscribe(s -> true, s -> { throw new RuntimeException("boom"); });
        bus.subscribe(s -> true, s -> { received.add(s); latch.countDown(); });
        bus.publish(new MultiSwarmSignal.Progress(UUID.randomUUID(), Set.of("x"),
                System.currentTimeMillis(), new SwarmProgress(0.5, 0.5, 0.5, Instant.now())));
        assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(received).hasSize(1);
    }

    @Test
    void close_does_not_throw() {
        bus.close();
    }

    @Test
    void publish_after_close_does_not_throw() {
        bus.subscribe(s -> true, s -> {});
        bus.close();
        bus.publish(new MultiSwarmSignal.Progress(UUID.randomUUID(), Set.of("x"),
                System.currentTimeMillis(), new SwarmProgress(0.5, 0.5, 0.5, Instant.now())));
    }

    @Test
    void publish_delivers_in_order_to_same_subscriber() throws InterruptedException {
        var received = new ArrayList<MultiSwarmSignal>();
        int messageCount = 20;
        var latch = new CountDownLatch(messageCount);
        bus.subscribe(s -> true, s -> {
            received.add(s);
            latch.countDown();
        });
        var signals = new ArrayList<MultiSwarmSignal>();
        for (int i = 0; i < messageCount; i++) {
            var signal = new MultiSwarmSignal.Progress(UUID.randomUUID(), Set.of("seq-" + i),
                    System.currentTimeMillis(), new SwarmProgress(i, 0, 0, Instant.now()));
            signals.add(signal);
            bus.publish(signal);
        }
        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(received).containsExactlyElementsOf(signals);
    }
}
