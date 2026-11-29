package io.casehub.agency.summarisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/**
 * One runner serves every tenant on its bus, so a drained batch can hold events from several.
 * Each tenant's events must be summarised against that tenant's state and published under that
 * tenant's id, never folded into whichever tenant happened to be first in the batch.
 */
class RunnerTenantIsolationTest {

    private static final EventLevel INPUT = new EventLevel("input", 0);
    private static final EventLevel OUTPUT = new EventLevel("output", 1);

    /** State and output are the comma-joined payloads this partition has seen so far. */
    private static final ContentSummariser<String, String> JOINING = (items, previous) ->
            CompletableFuture.completedFuture(
                    (previous == null ? "" : previous + ",") + String.join(",", items));

    private static LevelEvent<String> event(String payload, String tenancyId) {
        return new LevelEvent<>(payload, 1, INPUT, tenancyId);
    }

    @Test
    void mixedTenancyBatchIsSummarisedPerTenant() {
        var bus = new EventStreamBus<String>();
        var published = new ArrayList<LevelEvent<String>>();
        bus.subscribe(e -> true, published::add);
        var runner = SummarisationRunner.builder(JOINING.asSummariser(), bus, OUTPUT)
                .windowPolicy(WindowPolicy.ofCount(3))
                .build();

        runner.collect(event("a1", "tenant-a"));
        runner.collect(event("b1", "tenant-b"));
        runner.collect(event("a2", "tenant-a"));
        runner.tick(10);

        assertThat(published)
                .extracting(LevelEvent::tenancyId, LevelEvent::payload)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("tenant-a", "a1,a2"),
                        org.assertj.core.groups.Tuple.tuple("tenant-b", "b1"));
    }

    @Test
    void eachTenantKeepsItsOwnStateAcrossMixedBatches() {
        var bus = new EventStreamBus<String>();
        var published = new ArrayList<LevelEvent<String>>();
        bus.subscribe(e -> true, published::add);
        var runner = SummarisationRunner.builder(JOINING.asSummariser(), bus, OUTPUT)
                .windowPolicy(WindowPolicy.ofCount(2))
                .build();

        runner.collect(event("a1", "tenant-a"));
        runner.collect(event("b1", "tenant-b"));
        runner.tick(10);
        published.clear();
        runner.collect(event("b2", "tenant-b"));
        runner.collect(event("a2", "tenant-a"));
        runner.tick(20);

        assertThat(published)
                .extracting(LevelEvent::tenancyId, LevelEvent::payload)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("tenant-a", "a1,a2"),
                        org.assertj.core.groups.Tuple.tuple("tenant-b", "b1,b2"));
    }

    @Test
    void eventsWithoutTenancyStayTogether() {
        var bus = new EventStreamBus<String>();
        var published = new ArrayList<LevelEvent<String>>();
        bus.subscribe(e -> true, published::add);
        var runner = SummarisationRunner.builder(JOINING.asSummariser(), bus, OUTPUT)
                .windowPolicy(WindowPolicy.ofCount(2))
                .build();

        runner.collect(event("x", null));
        runner.collect(event("y", null));
        runner.tick(10);

        assertThat(published).hasSize(1);
        assertThat(published.get(0).tenancyId()).isNull();
        assertThat(published.get(0).payload()).isEqualTo("x,y");
    }

    @Test
    void failureInOneTenantDoesNotLoseAnotherTenantsOutput() {
        ContentSummariser<String, String> failsForB = (items, previous) -> {
            if (items.contains("b1")) {
                return CompletableFuture.failedFuture(new IllegalStateException("boom"));
            }
            return CompletableFuture.completedFuture(String.join(",", items));
        };
        var bus = new EventStreamBus<String>();
        var published = new ArrayList<LevelEvent<String>>();
        bus.subscribe(e -> true, published::add);
        var failed = new ArrayList<List<LevelEvent<String>>>();
        var runner = SummarisationRunner.builder(failsForB.asSummariser(), bus, OUTPUT)
                .windowPolicy(WindowPolicy.ofCount(2))
                .onFailure(failed::add)
                .build();

        runner.collect(event("a1", "tenant-a"));
        runner.collect(event("b1", "tenant-b"));
        runner.tick(10);

        assertThat(published).extracting(LevelEvent::payload).containsExactly("a1");
        assertThat(failed).hasSize(1);
        assertThat(failed.get(0)).extracting(LevelEvent::payload).containsExactly("b1");
    }
}
