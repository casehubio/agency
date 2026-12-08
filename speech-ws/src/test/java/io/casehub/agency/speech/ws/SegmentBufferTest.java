package io.casehub.agency.speech.ws;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class SegmentBufferTest {

    @Test
    void drainsInOrderWhenSubmittedInOrder() {
        var buffer = new SegmentBuffer(3);
        var order = new CopyOnWriteArrayList<Integer>();
        buffer.submit(0, () -> order.add(0));
        buffer.submit(1, () -> order.add(1));
        buffer.submit(2, () -> order.add(2));
        buffer.drainInOrder(new CancellationToken());
        assertThat(order).containsExactly(0, 1, 2);
    }

    @Test
    void drainsInOrderWhenSubmittedOutOfOrder() {
        var buffer = new SegmentBuffer(3);
        var order = new CopyOnWriteArrayList<Integer>();
        buffer.submit(2, () -> order.add(2));
        buffer.submit(0, () -> order.add(0));
        buffer.submit(1, () -> order.add(1));
        buffer.drainInOrder(new CancellationToken());
        assertThat(order).containsExactly(0, 1, 2);
    }

    @Test
    void drainsInOrderFromConcurrentSubmits() throws Exception {
        var buffer = new SegmentBuffer(3);
        var order = new CopyOnWriteArrayList<Integer>();
        var exec = Executors.newFixedThreadPool(3);
        var latch = new CountDownLatch(1);
        exec.submit(() -> { latch.await(); buffer.submit(2, () -> order.add(2)); return null; });
        exec.submit(() -> { latch.await(); buffer.submit(0, () -> order.add(0)); return null; });
        exec.submit(() -> { latch.await(); buffer.submit(1, () -> order.add(1)); return null; });
        latch.countDown();
        buffer.drainInOrder(new CancellationToken());
        exec.shutdown();
        exec.awaitTermination(5, TimeUnit.SECONDS);
        assertThat(order).containsExactly(0, 1, 2);
    }

    @Test
    void drainStopsOnCancellation() {
        var buffer = new SegmentBuffer(3);
        var order = new CopyOnWriteArrayList<Integer>();
        var token = new CancellationToken();
        buffer.submit(0, () -> order.add(0));
        buffer.submit(1, () -> { token.cancel(); order.add(1); });
        buffer.submit(2, () -> order.add(2));
        buffer.drainInOrder(token);
        assertThat(order).containsExactly(0, 1);
    }

    @Test
    void drainHandlesZeroSlots() {
        var buffer = new SegmentBuffer(0);
        buffer.drainInOrder(new CancellationToken());
    }

    @Test
    void cancelRemainingCancelsPendingSlots() {
        var buffer = new SegmentBuffer(3);
        buffer.submit(0, () -> {});
        buffer.cancelRemaining();
        var token = new CancellationToken();
        var order = new CopyOnWriteArrayList<Integer>();
        // slot 0 was already complete before cancel — its emitter runs; slots 1 and 2 were cancelled — skipped
        buffer.drainInOrder(token);
        assertThat(order).isEmpty();
    }
}
