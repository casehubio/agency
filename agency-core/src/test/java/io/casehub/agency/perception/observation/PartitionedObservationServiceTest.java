package io.casehub.agency.perception.observation;

import io.casehub.agency.summarisation.EventLevel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class PartitionedObservationServiceTest {

    static final EventLevel LEVEL = new EventLevel("test", 0);

    record TestEvent(String observer, String partition, String text, long ts) {}

    ObservationRenderer<TestEvent> verbatimRenderer = (events, ctx) ->
            CompletableFuture.completedFuture(new ObservationResult(
                    events.stream().map(e -> e.payload().text()).reduce("", (a, b) -> a + b + "\n"),
                    List.of(), events.size(), ctx.timeSinceLastDrain(), ObservationTier.VERBATIM));

    VisibilityPolicy<TestEvent, String> simplePolicy = event ->
            Map.of(event.observer(), Set.of(event.partition()));

    PartitionedObservationService<TestEvent, String> createService() {
        return new PartitionedObservationService<>(
                verbatimRenderer, simplePolicy, TestEvent::ts, LEVEL);
    }

    @Test
    void publishAndDrain_singleObserverSinglePartition() {
        var service = createService();
        service.addObserver("alice", "room-a");

        service.publishEvent(new TestEvent("alice", "room-a", "hello", 1000));

        var drain = service.drain("alice", "room-a", 2000);
        assertThat(drain.currentPartition().eventCount()).isEqualTo(1);
        assertThat(drain.currentPartition().renderedText()).contains("hello");
        assertThat(drain.rememberedPartitions()).isEmpty();
    }

    @Test
    void publishEvent_routesOnlyToMatchingObserver() {
        var service = createService();
        service.addObserver("alice", "room-a");
        service.addObserver("bob", "room-a");

        service.publishEvent(new TestEvent("alice", "room-a", "alice-only", 1000));

        var aliceDrain = service.drain("alice", "room-a", 2000);
        assertThat(aliceDrain.currentPartition().eventCount()).isEqualTo(1);

        var bobDrain = service.drain("bob", "room-a", 2000);
        assertThat(bobDrain.currentPartition().eventCount()).isZero();
    }

    @Test
    void partitionTransition_previousPartitionBecomesRemembered() {
        var service = createService();
        service.addObserver("alice", "room-a");

        service.publishEvent(new TestEvent("alice", "room-a", "event-in-a", 1000));

        var drain = service.drain("alice", "room-b", 2000);
        assertThat(drain.currentPartition().eventCount()).isZero();
        assertThat(drain.rememberedPartitions()).containsKey("room-a");
        assertThat(drain.rememberedPartitions().get("room-a").result().eventCount()).isEqualTo(1);
    }

    @Test
    void rememberedPartition_cachedAfterFirstDrain() {
        var service = createService();
        service.addObserver("alice", "room-a");

        service.publishEvent(new TestEvent("alice", "room-a", "event-in-a", 1000));

        service.drain("alice", "room-b", 2000);
        var secondDrain = service.drain("alice", "room-b", 3000);

        assertThat(secondDrain.rememberedPartitions()).containsKey("room-a");
        assertThat(secondDrain.rememberedPartitions().get("room-a").cachedAt()).isEqualTo(2000);
    }

    @Test
    void unknownObserver_returnsEmptyDrain() {
        var service = createService();
        var drain = service.drain("nobody", "room-a", 1000);
        assertThat(drain.currentPartition().eventCount()).isZero();
        assertThat(drain.rememberedPartitions()).isEmpty();
    }

    @Test
    void multiObserverVisibility() {
        VisibilityPolicy<TestEvent, String> broadcastPolicy = event ->
                Map.of("alice", Set.of(event.partition()),
                       "bob", Set.of(event.partition()));

        var service = new PartitionedObservationService<>(
                verbatimRenderer, broadcastPolicy, TestEvent::ts, LEVEL);
        service.addObserver("alice", "room-a");
        service.addObserver("bob", "room-a");

        service.publishEvent(new TestEvent("alice", "room-a", "broadcast", 1000));

        assertThat(service.drain("alice", "room-a", 2000).currentPartition().eventCount()).isEqualTo(1);
        assertThat(service.drain("bob", "room-a", 2000).currentPartition().eventCount()).isEqualTo(1);
    }

    @Test
    void clear_removesAllObservers() {
        var service = createService();
        service.addObserver("alice", "room-a");
        service.publishEvent(new TestEvent("alice", "room-a", "hello", 1000));

        service.clear();

        var drain = service.drain("alice", "room-a", 2000);
        assertThat(drain.currentPartition().eventCount()).isZero();
    }

    @Test
    void levelResolver_assignsPerEventLevels() {
        EventLevel high = new EventLevel("high", 10);
        EventLevel low  = new EventLevel("low", 0);

        List<EventLevel> seenLevels = new ArrayList<>();
        ObservationRenderer<TestEvent> capturingRenderer = (events, ctx) -> {
            events.forEach(e -> seenLevels.add(e.level()));
            return CompletableFuture.completedFuture(new ObservationResult(
                    "", List.of(), events.size(), ctx.timeSinceLastDrain(), ObservationTier.VERBATIM));
        };

        Function<TestEvent, EventLevel> resolver = e ->
                                                           e.text().startsWith("important") ? high : low;

        var service = new PartitionedObservationService<>(
                capturingRenderer, simplePolicy, TestEvent::ts, resolver);
        service.addObserver("alice", "room-a");

        service.publishEvent(new TestEvent("alice", "room-a", "important-msg", 1000));
        service.publishEvent(new TestEvent("alice", "room-a", "routine-msg", 2000));

        service.drain("alice", "room-a", 3000);

        assertThat(seenLevels).containsExactly(high, low);
    }


    @Test
    void tenancyIdExtractor_propagatesToLevelEvent() {
        var capturedEvents = new ArrayList<io.casehub.agency.summarisation.LevelEvent<TestEvent>>();
        ObservationRenderer<TestEvent> capturingRenderer = (events, ctx) -> {
            capturedEvents.addAll(events);
            return CompletableFuture.completedFuture(new ObservationResult(
                    "rendered", List.of(), events.size(), ctx.timeSinceLastDrain(), ObservationTier.VERBATIM));
        };

        var service = new PartitionedObservationService<>(
                capturingRenderer, simplePolicy, TestEvent::ts, e -> LEVEL, e -> "tenant-" + e.observer());
        service.addObserver("alice", "room-a");

        service.publishEvent(new TestEvent("alice", "room-a", "hello", 1000));
        service.drain("alice", "room-a", 2000);

        assertThat(capturedEvents).hasSize(1);
        assertThat(capturedEvents.get(0).tenancyId()).isEqualTo("tenant-alice");
    }

    @Test
    void rememberedPartition_refreshesOnNewEvents() {
        var service = createService();
        service.addObserver("alice", "room-a");

        service.publishEvent(new TestEvent("alice", "room-a", "first", 1000));

        var drain1 = service.drain("alice", "room-b", 2000);
        assertThat(drain1.rememberedPartitions().get("room-a").result().renderedText()).contains("first");
        assertThat(drain1.rememberedPartitions().get("room-a").cachedAt()).isEqualTo(2000);

        service.publishEvent(new TestEvent("alice", "room-a", "second", 2500));

        var drain2 = service.drain("alice", "room-b", 3000);
        assertThat(drain2.rememberedPartitions().get("room-a").result().renderedText()).contains("second");
        assertThat(drain2.rememberedPartitions().get("room-a").cachedAt()).isEqualTo(3000);
    }

    @Test
    void evictPartition_removesAccumulatorAndCache() {
        var service = createService();
        service.addObserver("alice", "room-a");

        service.publishEvent(new TestEvent("alice", "room-a", "cached", 1000));
        service.drain("alice", "room-b", 2000);
        assertThat(service.drain("alice", "room-b", 2500)
                          .rememberedPartitions()).containsKey("room-a");

        service.evictPartition("alice", "room-a");

        var afterEvict = service.drain("alice", "room-b", 3000);
        assertThat(afterEvict.rememberedPartitions()).doesNotContainKey("room-a");
    }

    @Test
    void evictPartition_unknownObserver_noOp() {
        var service = createService();
        service.evictPartition("nobody", "room-a");
    }


}
