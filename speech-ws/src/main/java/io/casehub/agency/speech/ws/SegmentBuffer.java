package io.casehub.agency.speech.ws;

import java.util.concurrent.CompletableFuture;

public final class SegmentBuffer {
    private final CompletableFuture<Runnable>[] slots;

    @SuppressWarnings("unchecked")
    public SegmentBuffer(int slotCount) {
        slots = new CompletableFuture[slotCount];
        for (int i = 0; i < slotCount; i++) {
            slots[i] = new CompletableFuture<>();
        }
    }

    public void submit(int index, Runnable emitter) {
        slots[index].complete(emitter);
    }

    public void drainInOrder(CancellationToken token) {
        for (var slot : slots) {
            if (token.isCancelled()) return;
            try {
                Runnable emitter = slot.join();
                emitter.run();
                if (token.isCancelled()) return;
            } catch (java.util.concurrent.CancellationException | java.util.concurrent.CompletionException e) {
                // slot was cancelled or its producer failed — skip
            }
        }
    }

    public void cancelRemaining() {
        for (var slot : slots) {
            slot.cancel(false);
        }
    }
}
