package io.casehub.agency.summarisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A summariser or compactor that throws on the caller's thread (every {@link Summariser#ofSync}
 * summariser does) must be treated like one whose stage fails: the drained batch is handed to
 * {@code onFailure}, nothing escapes {@code tick()}, and other work in the same tick still runs.
 */
class RunnerSynchronousFailureTest {

    private static final EventLevel INPUT = new EventLevel("input", 0);
    private static final EventLevel OUTPUT = new EventLevel("output", 1);

    private static LevelEvent<String> event(String payload) {
        return new LevelEvent<>(payload, 1, INPUT, "t1");
    }

    @Test
    void throwingSummariserHandsTheBatchToOnFailure() {
        Summariser<String, Integer> throwing = Summariser.ofSync(b -> {
            throw new IllegalStateException("boom");
        });
        var failed = new ArrayList<List<LevelEvent<String>>>();
        var runner = SummarisationRunner.builder(throwing, new EventStreamBus<Integer>(), OUTPUT)
                .windowPolicy(WindowPolicy.ofCount(2))
                .onFailure(failed::add)
                .build();
        runner.collect(event("a"));
        runner.collect(event("b"));

        assertThatCode(() -> runner.tick(10)).doesNotThrowAnyException();

        assertThat(failed).hasSize(1);
        assertThat(failed.get(0)).extracting(LevelEvent::payload).containsExactly("a", "b");
    }

    @Test
    void throwingCompactorHandsTheDrainedBatchToOnFailure() {
        Summariser<String, Integer> counting = Summariser.ofSync(b -> List.of(b.size()));
        var failed = new ArrayList<List<LevelEvent<String>>>();
        var runner = SummarisationRunner.builder(counting, new EventStreamBus<Integer>(), OUTPUT)
                .windowPolicy(WindowPolicy.ofCount(1))
                .compactor(batch -> {
                    throw new IllegalStateException("boom");
                })
                .onFailure(failed::add)
                .build();
        runner.collect(event("a"));

        assertThatCode(() -> runner.tick(10)).doesNotThrowAnyException();

        assertThat(failed).hasSize(1);
        assertThat(failed.get(0)).extracting(LevelEvent::payload).containsExactly("a");
    }

    @Test
    void throwingSummariserOnFlushHandsTheBatchToOnFailure() {
        Summariser<String, Integer> throwing = Summariser.ofSync(b -> {
            throw new IllegalStateException("boom");
        });
        var failed = new ArrayList<List<LevelEvent<String>>>();
        var runner = SummarisationRunner.builder(throwing, new EventStreamBus<Integer>(), OUTPUT)
                .windowPolicy(WindowPolicy.ofCount(5))
                .onFailure(failed::add)
                .build();
        runner.collect(event("a"));

        assertThatCode(runner::flush).doesNotThrowAnyException();

        assertThat(failed).hasSize(1);
    }

    @Test
    void keyedRunnerStillSummarisesOtherGroupsWhenOneGroupThrows() {
        Summariser<String, String> throwsOnBad = Summariser.ofSync(b -> {
            if (b.get(0).payload().equals("bad")) {
                throw new IllegalStateException("boom");
            }
            return List.of("ok:" + b.get(0).payload());
        });
        var bus = new EventStreamBus<String>();
        var received = new ArrayList<String>();
        bus.subscribe(e -> true, e -> received.add(e.payload()));
        var failed = new ArrayList<List<LevelEvent<String>>>();
        var runner = KeyedSummarisationRunner.<String, String, String>builder(
                        LevelEvent::payload, g -> g.size() >= 1, 30_000L,
                        throwsOnBad, bus, OUTPUT)
                .onFailure(failed::add)
                .build();
        runner.collect(event("good-1"));
        runner.collect(event("bad"));
        runner.collect(event("good-2"));

        assertThatCode(() -> runner.tick(10)).doesNotThrowAnyException();

        assertThat(received).containsExactlyInAnyOrder("ok:good-1", "ok:good-2");
        assertThat(failed).hasSize(1);
        assertThat(failed.get(0)).extracting(LevelEvent::payload).containsExactly("bad");
    }
}
