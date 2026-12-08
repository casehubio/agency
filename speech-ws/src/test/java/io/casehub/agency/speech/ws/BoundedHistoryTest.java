package io.casehub.agency.speech.ws;

import io.casehub.agency.speech.ConversationTurn;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class BoundedHistoryTest {

    @Test
    void emptyHistoryHasSizeZero() {
        var history = new BoundedHistory(10);
        assertThat(history.size()).isZero();
        assertThat(history.snapshot()).isEmpty();
    }

    @Test
    void addAndRetrieve() {
        var history = new BoundedHistory(10);
        history.add(new ConversationTurn("user", "hello"));
        assertThat(history.size()).isEqualTo(1);
        assertThat(history.snapshot()).hasSize(1);
        assertThat(history.snapshot().get(0).text()).isEqualTo("hello");
    }

    @Test
    void evictsOldestWhenFull() {
        var history = new BoundedHistory(3);
        history.add(new ConversationTurn("user", "one"));
        history.add(new ConversationTurn("assistant", "two"));
        history.add(new ConversationTurn("user", "three"));
        history.add(new ConversationTurn("assistant", "four"));
        assertThat(history.size()).isEqualTo(3);
        assertThat(history.snapshot().get(0).text()).isEqualTo("two");
    }

    @Test
    void snapshotIsDefensiveCopy() {
        var history = new BoundedHistory(10);
        history.add(new ConversationTurn("user", "hello"));
        var snap = history.snapshot();
        history.add(new ConversationTurn("assistant", "world"));
        assertThat(snap).hasSize(1);
    }

    @Test
    void lastAssistantTextReturnsLatestAssistantEntry() {
        var history = new BoundedHistory(10);
        history.add(new ConversationTurn("user", "hi"));
        assertThat(history.lastAssistantText()).isNull();
        history.add(new ConversationTurn("assistant", "hello"));
        assertThat(history.lastAssistantText()).isEqualTo("hello");
        history.add(new ConversationTurn("user", "bye"));
        assertThat(history.lastAssistantText()).isEqualTo("hello");
    }

    @Test
    void concurrentAccessIsSafe() throws Exception {
        var history = new BoundedHistory(50);
        var exec = Executors.newFixedThreadPool(4);
        var latch = new CountDownLatch(1);
        for (int t = 0; t < 4; t++) {
            int thread = t;
            exec.submit(() -> {
                latch.await();
                for (int i = 0; i < 100; i++) {
                    history.add(new ConversationTurn("user", "t" + thread + "-" + i));
                    history.snapshot();
                    history.size();
                    history.lastAssistantText();
                }
                return null;
            });
        }
        latch.countDown();
        exec.shutdown();
        exec.awaitTermination(5, TimeUnit.SECONDS);
        assertThat(history.size()).isLessThanOrEqualTo(50);
    }
}
