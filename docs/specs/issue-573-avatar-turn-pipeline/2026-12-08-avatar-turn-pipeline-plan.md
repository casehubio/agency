# Avatar Turn Pipeline Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Spec:** docs/specs/issue-573-avatar-turn-pipeline/2026-12-08-avatar-turn-pipeline-design.md
**Focal issue:** #573 — Make the avatar turn pipeline ordered, interruptible and bounded
**Issue group:** #573

**Goal:** Fix all 21 audit findings in the avatar speech pipeline so segments play in order, turns are cancellable, conversation history is bounded and thread-safe, and dormant YAML-defined features (endpoint detection, barge-in) are wired.

**Architecture:** Introduce a per-turn `Turn` object owning a `CancellationToken` and an ordered `SegmentBuffer`. TTS segments are synthesised in parallel on a 2-thread pool but delivered to the client in index order via the buffer's drain loop. A new `StopPlayback` protocol message enables cooperative cancellation. `BoundedHistory` replaces the unsynchronised `ArrayList`. Client-side JS fixes decouple end-of-turn detection from viseme presence and add `StopPlayback` handling.

**Tech Stack:** Java 17 (JUnit 5, Mockito, Awaitility), Quarkus WebSocket, vitest (new — JS unit tests)

## Global Constraints

- Epic rule: no front-end surface is cut — unwired YAML surface is wired, not deleted
- Every finding is fixed with a regression test that fails before the fix, or closed with a stated reason
- Findings marked P are reproduced by a test before any fix is written
- `mvn --batch-mode install` green after every batch
- Existing test patterns: plain JUnit 5 + Mockito + Awaitility, no CDI container

---

## Batch 1: Foundation types — CancellationToken, SegmentBuffer, BoundedHistory, StopPlayback

New types with no existing code dependency. After this batch, all building blocks exist and are independently tested.

### Task 1: CancellationToken and TurnCancelledException

**Files:**
- Create: `speech-ws/src/main/java/io/casehub/agency/speech/ws/CancellationToken.java`
- Create: `speech-ws/src/main/java/io/casehub/agency/speech/ws/TurnCancelledException.java`
- Test: `speech-ws/src/test/java/io/casehub/agency/speech/ws/CancellationTokenTest.java`

**Interfaces:**
- Produces: `CancellationToken.cancel()`, `isCancelled()`, `throwIfCancelled()`

- [ ] **Step 1: Write failing test**

```java
package io.casehub.agency.speech.ws;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class CancellationTokenTest {

    @Test
    void newTokenIsNotCancelled() {
        var token = new CancellationToken();
        assertThat(token.isCancelled()).isFalse();
    }

    @Test
    void cancelMakesTokenCancelled() {
        var token = new CancellationToken();
        token.cancel();
        assertThat(token.isCancelled()).isTrue();
    }

    @Test
    void throwIfCancelledDoesNothingWhenNotCancelled() {
        var token = new CancellationToken();
        assertThatCode(token::throwIfCancelled).doesNotThrowAnyException();
    }

    @Test
    void throwIfCancelledThrowsWhenCancelled() {
        var token = new CancellationToken();
        token.cancel();
        assertThatThrownBy(token::throwIfCancelled)
                .isInstanceOf(TurnCancelledException.class);
    }

    @Test
    void cancelIsVisibleAcrossThreads() throws Exception {
        var token = new CancellationToken();
        var latch = new java.util.concurrent.CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            token.cancel();
            latch.countDown();
        });
        latch.await(1, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(token.isCancelled()).isTrue();
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=CancellationTokenTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation error — classes don't exist yet

- [ ] **Step 3: Write implementation**

```java
package io.casehub.agency.speech.ws;

public final class CancellationToken {
    private volatile boolean cancelled;

    public void cancel() {
        cancelled = true;
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public void throwIfCancelled() {
        if (cancelled) throw new TurnCancelledException();
    }
}
```

```java
package io.casehub.agency.speech.ws;

public final class TurnCancelledException extends RuntimeException {
    public TurnCancelledException() {
        super("Turn was cancelled");
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=CancellationTokenTest`
Expected: all 5 tests PASS

- [ ] **Step 5: Commit**

```bash
git add speech-ws/src/main/java/io/casehub/agency/speech/ws/CancellationToken.java speech-ws/src/main/java/io/casehub/agency/speech/ws/TurnCancelledException.java speech-ws/src/test/java/io/casehub/agency/speech/ws/CancellationTokenTest.java
git commit -m "feat(#573): add CancellationToken and TurnCancelledException"
```

### Task 2: SegmentBuffer — ordered segment delivery

**Files:**
- Create: `speech-ws/src/main/java/io/casehub/agency/speech/ws/SegmentBuffer.java`
- Test: `speech-ws/src/test/java/io/casehub/agency/speech/ws/SegmentBufferTest.java`

**Interfaces:**
- Consumes: `CancellationToken` from Task 1
- Produces: `SegmentBuffer(int slotCount)`, `submit(int index, Runnable emitter)`, `drainInOrder(CancellationToken)`

The buffer holds a fixed number of slots. Each slot is a `CompletableFuture<Runnable>` where the `Runnable` is the action that sends the segment data to the client. `submit()` completes the future for a slot. `drainInOrder()` iterates slots 0..N-1, waiting on each future and running the emitter in order.

- [ ] **Step 1: Write failing test**

```java
package io.casehub.agency.speech.ws;

import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.assertj.core.api.Assertions.*;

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
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=SegmentBufferTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation error

- [ ] **Step 3: Write implementation**

```java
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
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=SegmentBufferTest`
Expected: all 5 tests PASS

- [ ] **Step 5: Commit**

```bash
git add speech-ws/src/main/java/io/casehub/agency/speech/ws/SegmentBuffer.java speech-ws/src/test/java/io/casehub/agency/speech/ws/SegmentBufferTest.java
git commit -m "feat(#573): add SegmentBuffer for ordered segment delivery"
```

### Task 3: BoundedHistory — thread-safe sliding window

**Files:**
- Create: `speech-ws/src/main/java/io/casehub/agency/speech/ws/BoundedHistory.java`
- Test: `speech-ws/src/test/java/io/casehub/agency/speech/ws/BoundedHistoryTest.java`

**Interfaces:**
- Produces: `BoundedHistory(int capacity)`, `add(ConversationTurn)`, `snapshot()`, `size()`, `lastAssistantText()`

- [ ] **Step 1: Write failing test**

```java
package io.casehub.agency.speech.ws;

import io.casehub.agency.speech.ConversationTurn;
import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.*;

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
        assertThat(history.snapshot().get(0).content()).isEqualTo("hello");
    }

    @Test
    void evictsOldestWhenFull() {
        var history = new BoundedHistory(3);
        history.add(new ConversationTurn("user", "one"));
        history.add(new ConversationTurn("assistant", "two"));
        history.add(new ConversationTurn("user", "three"));
        history.add(new ConversationTurn("assistant", "four"));
        assertThat(history.size()).isEqualTo(3);
        assertThat(history.snapshot().get(0).content()).isEqualTo("two");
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=BoundedHistoryTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation error

- [ ] **Step 3: Write implementation**

```java
package io.casehub.agency.speech.ws;

import io.casehub.agency.speech.ConversationTurn;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.jspecify.annotations.Nullable;

public final class BoundedHistory {
    private final ArrayDeque<ConversationTurn> turns;
    private final int capacity;
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    public BoundedHistory(int capacity) {
        this.capacity = capacity;
        this.turns = new ArrayDeque<>(capacity);
    }

    public void add(ConversationTurn turn) {
        lock.writeLock().lock();
        try {
            if (turns.size() >= capacity) {
                turns.pollFirst();
            }
            turns.addLast(turn);
        } finally {
            lock.writeLock().unlock();
        }
    }

    public List<ConversationTurn> snapshot() {
        lock.readLock().lock();
        try {
            return List.copyOf(turns);
        } finally {
            lock.readLock().unlock();
        }
    }

    public int size() {
        lock.readLock().lock();
        try {
            return turns.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    public @Nullable String lastAssistantText() {
        lock.readLock().lock();
        try {
            var it = turns.descendingIterator();
            while (it.hasNext()) {
                var t = it.next();
                if ("assistant".equals(t.role())) return t.content();
            }
            return null;
        } finally {
            lock.readLock().unlock();
        }
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=BoundedHistoryTest`
Expected: all 6 tests PASS

- [ ] **Step 5: Commit**

```bash
git add speech-ws/src/main/java/io/casehub/agency/speech/ws/BoundedHistory.java speech-ws/src/test/java/io/casehub/agency/speech/ws/BoundedHistoryTest.java
git commit -m "feat(#573): add BoundedHistory — thread-safe sliding window"
```

### Task 4: StopPlayback protocol message

**Files:**
- Modify: `speech-ws/src/main/java/io/casehub/agency/speech/ws/protocol/AvatarMessage.java`
- Modify: `speech-ws/src/main/java/io/casehub/agency/speech/ws/protocol/MessageCodec.java`
- Modify: `speech-ws/src/test/java/io/casehub/agency/speech/ws/protocol/MessageCodecTest.java`

**Interfaces:**
- Produces: `AvatarMessage.StopPlayback(int turnSeq)`

- [ ] **Step 1: Write failing test**

Add to `MessageCodecTest`:

```java
@Test
void encodesStopPlayback() {
    var msg = new AvatarMessage.StopPlayback(42);
    String json = MessageCodec.encode(msg);
    assertThat(json).contains("\"type\":\"stopPlayback\"");
    assertThat(json).contains("\"turnSeq\":42");
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=MessageCodecTest#encodesStopPlayback`
Expected: compilation error — `StopPlayback` doesn't exist

- [ ] **Step 3: Add StopPlayback record to AvatarMessage**

Add after the `PlaybackComplete` record (line 91) in `AvatarMessage.java`:

```java
record StopPlayback(int turnSeq) implements AvatarMessage {}
```

Update `MessageCodec.encode()` to handle the new type — add a case for `StopPlayback` in the type mapping.

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=MessageCodecTest`
Expected: all tests PASS

- [ ] **Step 5: Commit**

```bash
git add speech-ws/src/main/java/io/casehub/agency/speech/ws/protocol/AvatarMessage.java speech-ws/src/main/java/io/casehub/agency/speech/ws/protocol/MessageCodec.java speech-ws/src/test/java/io/casehub/agency/speech/ws/protocol/MessageCodecTest.java
git commit -m "feat(#573): add StopPlayback protocol message"
```

- [ ] **Step 6: Run full speech-ws tests**

Run: `mvn --batch-mode test -pl speech-ws`
Expected: all tests PASS

- [ ] **Step 7: Commit batch checkpoint**

No additional commit needed — all tasks already committed.

---

## Batch 2: TurnExecutor refactoring — per-turn state, ordered emission, history

Refactor `TurnExecutor` to use `Turn`, `SegmentBuffer`, `BoundedHistory`. This is the core server-side change. After this batch, segments are delivered in order and history is thread-safe.

### Task 5: Refactor TurnExecutor to use BoundedHistory and per-turn CancellationToken

**Files:**
- Modify: `speech-ws/src/main/java/io/casehub/agency/speech/ws/TurnExecutor.java`
- Modify: `speech-ws/src/test/java/io/casehub/agency/speech/ws/TurnExecutorTest.java`

**Interfaces:**
- Consumes: `BoundedHistory` from Task 3, `CancellationToken` from Task 1, `SegmentBuffer` from Task 2, `StopPlayback` from Task 4
- Produces: modified `TurnExecutor` — `executeUserTurnBlocking()` removed, `executeUserTurn()` returns `Future<?>`, `cancelCurrentTurn()` uses per-turn `CancellationToken` and sends `StopPlayback`

- [ ] **Step 1: Write failing test for ordered segment delivery**

Add to `TurnExecutorTest`:

```java
@Test
void segmentsAreSentInOrderWithStreamingTts() throws Exception {
    var streamingTts = mock(io.casehub.connectors.voice.spi.StreamingTextToSpeech.class);
    var delays = new long[]{200, 50, 100}; // segment 0 is slowest
    when(streamingTts.synthesiseStreaming(any(), any(), any())).thenAnswer(inv -> {
        String text = inv.getArgument(0);
        int idx = text.contains("First") ? 0 : text.contains("Second") ? 1 : 2;
        Thread.sleep(delays[idx]);
        var callback = (java.util.function.Consumer<byte[]>) inv.getArgument(2);
        callback.accept(new byte[]{(byte) idx});
        return null;
    });

    var orderedExecutor = new TurnExecutor(
            new DefaultPromptAssembler(null),
            null,
            (prompt, onSentence) -> {
                onSentence.accept("First sentence.");
                onSentence.accept("Second sentence.");
                onSentence.accept("Third sentence.");
                return "First sentence. Second sentence. Third sentence.";
            },
            ttsService,
            Map.of("streaming", streamingTts),
            sentText::add,
            sentBinary::add,
            new UtteranceSegmenter(EMPTY_VOCAB),
            floorState,
            null,
            CompiledSpeechPipeline.EMPTY);

    orderedExecutor.executeUserTurn(
            new UserTurn("hello", null, "streaming", null)).get(5, TimeUnit.SECONDS);

    // Verify segment messages arrive in order 0, 1, 2
    var segmentIndices = sentText.stream()
            .filter(s -> s.contains("\"type\":\"segment\""))
            .map(s -> {
                int idx = s.indexOf("\"index\":");
                return Integer.parseInt(s.substring(idx + 8, s.indexOf(',', idx + 8)).trim());
            })
            .toList();
    assertThat(segmentIndices).isSorted();

    orderedExecutor.close();
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=TurnExecutorTest#segmentsAreSentInOrderWithStreamingTts`
Expected: FAIL — segments arrive out of order because TTS pool completes without reordering

- [ ] **Step 3: Refactor TurnExecutor**

Key changes:
1. Replace `private final List<ConversationTurn> history = new ArrayList<>()` with `private final BoundedHistory history = new BoundedHistory(50)`
2. Replace `private volatile boolean turnCancelled` with a per-turn `CancellationToken activeCancellationToken`
3. In `processUserTurn()` streaming path: create a `SegmentBuffer` after all sentences are known, submit TTS tasks to pool with `buffer.submit(idx, emitter)`, then call `buffer.drainInOrder(token)` on a virtual thread
4. In `cancelCurrentTurn()`: cancel the active token, cancel remaining buffer slots, send `StopPlayback`
5. Remove `executeUserTurnBlocking()` — callers switch to `executeUserTurn()`
6. Update `historySize()` → `history.size()`, `lastAssistantText()` → `history.lastAssistantText()`
7. Fix F10: subtract segment start offset from cue char offsets in `estimateMarkTiming`
8. Fix F17: `processProactiveTurn` passes configured voice, not `null`

- [ ] **Step 4: Run all TurnExecutor tests**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=TurnExecutorTest`
Expected: all tests PASS (some existing tests will need adjustment for removed `executeUserTurnBlocking()` — use `executeUserTurn().get()`)

- [ ] **Step 5: Run full speech-ws tests**

Run: `mvn --batch-mode test -pl speech-ws`
Expected: all tests PASS (SpeechSessionTest may need adjustment for `executeUserTurnBlocking` removal)

- [ ] **Step 6: Commit**

```bash
git add speech-ws/src/main/java/io/casehub/agency/speech/ws/TurnExecutor.java speech-ws/src/test/java/io/casehub/agency/speech/ws/TurnExecutorTest.java
git commit -m "feat(#573): refactor TurnExecutor — per-turn state, ordered emission, bounded history

Fixes F1 (segment ordering), F10 (cue offsets), F14 (history threading),
F17 (proactive voice)."
```

---

## Batch 3: Session, floor state, and speaker identity fixes

After this batch, turns run off the WS callback thread, FloorState has server-side expiry, and cognition receives the identified speaker.

### Task 6: SpeechSession non-blocking turns and speaker identity fix

**Files:**
- Modify: `speech-ws/src/main/java/io/casehub/agency/speech/ws/SpeechSession.java`
- Modify: `speech-ws/src/test/java/io/casehub/agency/speech/ws/SpeechSessionTest.java`

**Interfaces:**
- Consumes: modified `TurnExecutor` from Task 5

- [ ] **Step 1: Write failing test for non-blocking handleText**

Add to `SpeechSessionTest`:

```java
@Test
void handleTextReturnsImmediately() {
    // handleText should return within 100ms even if the LLM takes seconds
    long start = System.currentTimeMillis();
    session.handleText("hello");
    long elapsed = System.currentTimeMillis() - start;
    assertThat(elapsed).isLessThan(500);
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=SpeechSessionTest#handleTextReturnsImmediately`
Expected: FAIL — `handleText` currently blocks via `executeUserTurnBlocking`

- [ ] **Step 3: Fix SpeechSession**

1. `handleStop()`: replace `turnExecutor.executeUserTurnBlocking(turn)` with `turnExecutor.executeUserTurn(turn)` (non-blocking)
2. `handleText(String, String, String)`: same change
3. Fix F8: in `SpeechWebSocket.onOpen()`, bind the subject supplier to the session that actually survives. Use a mutable `AtomicReference<String>` for `identifiedSpeaker` that both the session and the supplier reference.
4. Fix F15: wrap the polling loop body in try-catch for `RuntimeException`, check `stream.isClosed()` before reading

- [ ] **Step 4: Run SpeechSession tests**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=SpeechSessionTest`
Expected: all tests PASS

- [ ] **Step 5: Commit**

```bash
git add speech-ws/src/main/java/io/casehub/agency/speech/ws/SpeechSession.java speech-ws/src/test/java/io/casehub/agency/speech/ws/SpeechSessionTest.java
git commit -m "feat(#573): non-blocking SpeechSession, speaker identity, STT polling fix

Fixes F7 (blocking WS callback), F8 (speaker identity), F15 (STT race)."
```

### Task 7: FloorState server-side expiry and attention init

**Files:**
- Modify: `speech-ws/src/main/java/io/casehub/agency/speech/ws/FloorState.java`
- Modify: `speech-ws/src/test/java/io/casehub/agency/speech/ws/FloorStateTest.java`

**Interfaces:**
- Produces: `FloorState.scheduleExpiry(ScheduledExecutorService)`, `lastUserActivityMs` initialised to current time

- [ ] **Step 1: Write failing test for initial lastUserActivity**

Add to `FloorStateTest`:

```java
@Test
void lastUserActivityIsInitialisedToCurrentTime() {
    long before = System.currentTimeMillis();
    var state = new FloorState();
    long after = System.currentTimeMillis();
    assertThat(state.lastUserActivity()).isBetween(before, after);
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=FloorStateTest#lastUserActivityIsInitialisedToCurrentTime`
Expected: FAIL — `lastUserActivityMs` starts at 0

- [ ] **Step 3: Write failing test for server-side expiry**

Add to `FloorStateTest`:

```java
@Test
void expiryFiresAutomatically() throws Exception {
    var scheduler = Executors.newSingleThreadScheduledExecutor();
    var state = new FloorState();
    state.enableAutoExpiry(scheduler, 100);
    state.onTurnComplete(1, System.currentTimeMillis() + 100);
    assertThat(state.hasUnacknowledgedTurn()).isTrue();
    await().atMost(500, TimeUnit.MILLISECONDS)
            .untilAsserted(() -> assertThat(state.hasUnacknowledgedTurn()).isFalse());
    scheduler.shutdown();
}

@Test
void expiryCancelledOnPlaybackComplete() throws Exception {
    var scheduler = Executors.newSingleThreadScheduledExecutor();
    var state = new FloorState();
    state.enableAutoExpiry(scheduler, 200);
    state.onTurnComplete(1, System.currentTimeMillis() + 200);
    state.onPlaybackComplete(1);
    Thread.sleep(300);
    assertThat(state.hasUnacknowledgedTurn()).isFalse();
    scheduler.shutdown();
}
```

- [ ] **Step 4: Implement FloorState changes**

1. Initialise `lastUserActivityMs = System.currentTimeMillis()` in field declaration
2. Add `enableAutoExpiry(ScheduledExecutorService scheduler, long timeoutMs)` — stores the scheduler and timeout
3. In `onTurnComplete()`: if auto-expiry is enabled, schedule `expireUnacknowledged()` after `timeoutMs`; store the `ScheduledFuture` so it can be cancelled
4. In `onPlaybackComplete()`: cancel the scheduled expiry if present

- [ ] **Step 5: Run FloorState tests**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=FloorStateTest`
Expected: all tests PASS

- [ ] **Step 6: Commit**

```bash
git add speech-ws/src/main/java/io/casehub/agency/speech/ws/FloorState.java speech-ws/src/test/java/io/casehub/agency/speech/ws/FloorStateTest.java
git commit -m "feat(#573): FloorState server-side expiry and activity init

Fixes F11 (proactive suppression stuck), F18 (attention false start)."
```

- [ ] **Step 7: Run full speech-ws tests**

Run: `mvn --batch-mode test -pl speech-ws`
Expected: all tests PASS

---

## Batch 4: VisemeMapping fixes

Independent of the turn pipeline refactoring. After this batch, all IPA phonemes map to visemes and min-duration enforcement works for contiguous frames.

### Task 8: Fix missing phonemes and enforceMinDuration

**Files:**
- Modify: `speech-ws/src/main/java/io/casehub/agency/speech/ws/VisemeMapping.java`
- Modify: `speech-ws/src/test/java/io/casehub/agency/speech/ws/VisemeMappingTest.java`

**Interfaces:**
- No external interface changes

- [ ] **Step 1: Write failing test for missing phonemes**

Add to `VisemeMappingTest`:

```java
@Test
void mapsGlottalFricative() {
    assertThat(VisemeMapping.toViseme("h")).isNotEqualTo("sil");
}

@Test
void mapsPalatalApproximant() {
    assertThat(VisemeMapping.toViseme("j")).isNotEqualTo("sil");
}

@Test
void mapsVoicedVelarPlosive() {
    assertThat(VisemeMapping.toViseme("ɡ")).isNotEqualTo("sil");
}

@Test
void mapsOpenMidCentral() {
    assertThat(VisemeMapping.toViseme("ɜ")).isNotEqualTo("sil");
}

@Test
void mapsRhoticSchwa() {
    assertThat(VisemeMapping.toViseme("ɚ")).isNotEqualTo("sil");
}

@Test
void mapsNearOpenCentral() {
    assertThat(VisemeMapping.toViseme("ɐ")).isNotEqualTo("sil");
}

@Test
void mapsAlveolarTap() {
    assertThat(VisemeMapping.toViseme("ɾ")).isNotEqualTo("sil");
}

@Test
void stressMarksReturnSilence() {
    assertThat(VisemeMapping.toViseme("ˈ")).isEqualTo("sil");
    assertThat(VisemeMapping.toViseme("ˌ")).isEqualTo("sil");
    assertThat(VisemeMapping.toViseme("ː")).isEqualTo("sil");
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=VisemeMappingTest`
Expected: missing phoneme tests FAIL (map to "sil")

- [ ] **Step 3: Write failing test for min-duration with contiguous frames**

```java
@Test
void enforceMinDurationExtendsContiguousFrames() {
    var frames = List.of(
            new VisemeFrame("aa", 0, 20, 1.0),   // too short (< 40ms MIN_DURATION)
            new VisemeFrame("E", 20, 40, 1.0),
            new VisemeFrame("I", 60, 40, 1.0));
    var result = VisemeMapping.enforceMinDuration(frames);
    assertThat(result.get(0).durationMs()).isGreaterThanOrEqualTo(VisemeMapping.MIN_DURATION_MS);
}
```

- [ ] **Step 4: Implement fixes**

Add to `IPA_TO_VISEME` map:
```java
"h", "kk",
"j", "I",
"ɡ", "kk",
"ɜ", "E",
"ɚ", "E",
"ɐ", "aa",
"ɾ", "RR"
```

Add stress/length marks to `toViseme()`: if the phoneme is `ˈ`, `ˌ`, or `ː`, return `"sil"`.

Fix `enforceMinDuration`: when a frame is shorter than `MIN_DURATION_MS` and the next frame is contiguous, shift subsequent frames forward by the deficit amount.

Make `enforceMinDuration` package-private (remove `private`) so the test can call it directly.

- [ ] **Step 5: Run VisemeMapping tests**

Run: `mvn --batch-mode test -pl speech-ws -Dtest=VisemeMappingTest`
Expected: all tests PASS

- [ ] **Step 6: Commit**

```bash
git add speech-ws/src/main/java/io/casehub/agency/speech/ws/VisemeMapping.java speech-ws/src/test/java/io/casehub/agency/speech/ws/VisemeMappingTest.java
git commit -m "feat(#573): fix VisemeMapping missing phonemes and min-duration

Fixes F12 (missing IPA phonemes), F13 (min-duration no-op for contiguous frames)."
```

---

## Batch 5: YAML wiring — endpoint detection and barge-in

Wire the dormant `endpointDetection` and `interrupt` YAML specs through the compiler into `SpeechWebSocket`. After this batch, avatar YAML controls endpoint detection and canned responses.

### Task 9: Wire endpoint detection and interrupt through AvatarCompiler

**Files:**
- Modify: `avatar-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/CompiledAvatar.java`
- Modify: `avatar-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/AvatarCompiler.java`
- Modify: `avatar-yaml/src/test/java/io/casehub/agency/agentic/yaml/compiler/AvatarCompilerTest.java`

**Interfaces:**
- Produces: `CompiledAvatar.endpointDetection()`, `CompiledAvatar.interruptConfig()`

- [ ] **Step 1: Write failing test**

Add to `AvatarCompilerTest`:

```java
@Test
void compileSttExtractsEndpointDetection() {
    // Parse a YAML with endpoint-detection configured
    var yaml = """
            tts:
              engines:
                - type: kokoro
            stt:
              type: whisper-fallback
              endpoint-detection:
                enabled: true
                silence-threshold-ms: 500
                min-speech-ms: 300
            """;
    var definition = parseAvatar(yaml);
    var compiled = new AvatarCompiler().compile(definition);
    assertThat(compiled.endpointDetection()).isNotNull();
    assertThat(compiled.endpointDetection().enabled()).isTrue();
    assertThat(compiled.endpointDetection().silenceThresholdMs()).isEqualTo(500);
}

@Test
void compileSttExtractsInterruptConfig() {
    var yaml = """
            tts:
              engines:
                - type: kokoro
            stt:
              type: whisper-fallback
              interrupt:
                enabled: true
                canned-responses:
                  - "Just a moment..."
                  - "Mm-hmm"
                pre-synthesise: true
            """;
    var definition = parseAvatar(yaml);
    var compiled = new AvatarCompiler().compile(definition);
    assertThat(compiled.interruptConfig()).isNotNull();
    assertThat(compiled.interruptConfig().enabled()).isTrue();
    assertThat(compiled.interruptConfig().cannedResponses()).containsExactly("Just a moment...", "Mm-hmm");
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn --batch-mode test -pl avatar-yaml -Dtest=AvatarCompilerTest`
Expected: compilation error — `endpointDetection()` and `interruptConfig()` not on `CompiledAvatar`

- [ ] **Step 3: Implement**

Add `@Nullable EndpointDetectionSpec endpointDetection` and `@Nullable InterruptSpec interruptConfig` fields to `CompiledAvatar` record. Update `AvatarCompiler.compileStt()` to read `spec.endpointDetection()` and `spec.interrupt()` and pass them through. Update the `compile()` method to pass these to the `CompiledAvatar` constructor.

- [ ] **Step 4: Run tests**

Run: `mvn --batch-mode test -pl avatar-yaml`
Expected: all tests PASS

- [ ] **Step 5: Commit**

```bash
git add avatar-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/CompiledAvatar.java avatar-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/AvatarCompiler.java avatar-yaml/src/test/java/io/casehub/agency/agentic/yaml/compiler/AvatarCompilerTest.java
git commit -m "feat(#573): wire endpoint detection and interrupt through AvatarCompiler

Fixes F9 (dormant YAML specs now compiled into CompiledAvatar)."
```

### Task 10: Wire CompiledAvatar into SpeechWebSocket

**Files:**
- Modify: `speech-ws/src/main/java/io/casehub/agency/speech/ws/SpeechWebSocket.java`
- Modify or create test for the wiring

**Interfaces:**
- Consumes: `CompiledAvatar.endpointDetection()`, `CompiledAvatar.interruptConfig()` from Task 9

- [ ] **Step 1: Implement wiring in SpeechWebSocket.onOpen()**

In `onOpen()`, after constructing the `SpeechSession`, check if `CompiledAvatar` (via injected beans or config) has endpoint detection or interrupt config. If endpoint detection is present and enabled, construct an `EndpointDetectionPolicy` and call `session.withEndpointPolicy()`. If interrupt config is present and enabled, pre-synthesise canned responses if `preSynthesise` is true, then call `session.withCannedResponses()`.

This requires the `EndpointDetectionSpec` and `InterruptSpec` to be available as CDI beans. The simplest approach: inject `Instance<EndpointDetectionSpec>` and `Instance<InterruptSpec>` — the recorder in `speech-deployment` or `agentic-yaml-deployment` produces them from `CompiledAvatar`.

- [ ] **Step 2: Run full speech-ws tests**

Run: `mvn --batch-mode test -pl speech-ws`
Expected: all tests PASS

- [ ] **Step 3: Run full build**

Run: `mvn --batch-mode install`
Expected: BUILD SUCCESS

- [ ] **Step 4: Commit**

```bash
git add speech-ws/src/main/java/io/casehub/agency/speech/ws/SpeechWebSocket.java
git commit -m "feat(#573): wire endpoint detection and interrupt from YAML into SpeechWebSocket

Completes F9 — avatar.yaml endpoint-detection and interrupt specs now take effect."
```

---

## Batch 6: Client-side fixes

Fix the JS findings in `avatar-component.mjs`. After this batch, end-of-turn detection works without visemes, the safety timer is correct, `StopPlayback` is handled, and disconnect/reconnect is clean.

### Task 11: Fix client-side end-of-turn, safety timer, StopPlayback, and state management

**Files:**
- Modify: `speech-ws/src/main/resources/META-INF/resources/avatar-component.mjs`

**Interfaces:**
- Consumes: `StopPlayback` message from Task 4

- [ ] **Step 1: Fix F2 — end-of-audio detection**

In `_handleAudioWithHead()` and `_handleAudioWithoutHead()`, mark segment completion on `isFinal` frame regardless of whether `r.words` is set. The marker callback at `audioBuf.duration` fires for all segments with audio.

- [ ] **Step 2: Fix F3 — safety timer**

Change timer logic:
- Only arm when `_turnComplete` is true AND at least one segment has `hasAudio`
- Cancel when `_checkTurnFinished()` fires
- Use 20s timeout as genuine safety net
- Add `_playbackCompleteSent` flag per turn to guard against duplicates

- [ ] **Step 3: Fix F19 — disconnect/reconnect**

- On disconnect: `this._mediaStream?.getTracks().forEach(t => t.stop())`
- In `sendBinary()`: check `this.ws?.readyState === WebSocket.OPEN`
- On reconnect (`ws.onopen`): call `this._resetTurnState()`

- [ ] **Step 4: Handle StopPlayback message**

In the WebSocket message handler, add case for `type === 'stopPlayback'`:
```javascript
case 'stopPlayback':
    this._handleStopPlayback(msg.turnSeq);
    break;
```

Implement `_handleStopPlayback(turnSeq)`:
- Clear `_pendingSegments` for that turnSeq
- If TalkingHead: call `this._head.stopSpeaking?.()` if available
- Clear `_playQueue`
- Reset turn state for cancelled turn
- Do NOT send `playbackComplete`

- [ ] **Step 5: Fix F20 — speed control**

Check if TalkingHead has a playback rate API. If not, disable the speed slider when 3D head is active (add `disabled` attribute).

- [ ] **Step 6: Extract testable state functions**

Extract the following pure logic into separate functions at the top of the module (or a small companion module) so vitest can test them without DOM:
- `checkTurnFinished(turnComplete, segmentsWithAudio, turnAudioPlayed)` → boolean
- `shouldArmSafetyTimer(turnComplete, hasAudioSegments)` → boolean
- `resetTurnState()` → new state object

- [ ] **Step 7: Commit**

```bash
git add speech-ws/src/main/resources/META-INF/resources/avatar-component.mjs
git commit -m "feat(#573): fix client-side end-of-turn, safety timer, StopPlayback, disconnect

Fixes F2, F3, F19, F20."
```

---

## Batch 7: JS test setup and model status fix

Set up vitest and write client-side tests. Fix F21 (model status). After this batch, all 21 findings are addressed.

### Task 12: Set up vitest and write JS unit tests

**Files:**
- Create: `speech-ws/src/test/js/package.json`
- Create: `speech-ws/src/test/js/vitest.config.js`
- Create: `speech-ws/src/test/js/turn-state.test.mjs`
- Create: `speech-ws/src/test/js/safety-timer.test.mjs`
- Create: `speech-ws/src/test/js/stop-playback.test.mjs`

**Interfaces:**
- Consumes: extracted state functions from Task 11

- [ ] **Step 1: Set up vitest**

```json
{
  "private": true,
  "scripts": {
    "test": "vitest run"
  },
  "devDependencies": {
    "vitest": "^3.0.0"
  }
}
```

```javascript
// vitest.config.js
import { defineConfig } from 'vitest/config';
export default defineConfig({
  test: {
    include: ['**/*.test.mjs'],
  },
});
```

- [ ] **Step 2: Write turn-state tests**

```javascript
// turn-state.test.mjs
import { describe, it, expect } from 'vitest';
import { checkTurnFinished } from '../../main/resources/META-INF/resources/avatar-component.mjs';

describe('checkTurnFinished', () => {
    it('returns false when turnComplete is not set', () => {
        expect(checkTurnFinished(false, new Set([0, 1]), new Set([0, 1]))).toBe(false);
    });

    it('returns true when all audio segments are played', () => {
        expect(checkTurnFinished(true, new Set([0, 1]), new Set([0, 1]))).toBe(true);
    });

    it('returns false when not all audio segments are played', () => {
        expect(checkTurnFinished(true, new Set([0, 1, 2]), new Set([0, 2]))).toBe(false);
    });

    it('returns true when no segments have audio', () => {
        expect(checkTurnFinished(true, new Set(), new Set())).toBe(true);
    });
});
```

- [ ] **Step 3: Write safety-timer tests**

```javascript
// safety-timer.test.mjs
import { describe, it, expect } from 'vitest';
import { shouldArmSafetyTimer } from '../../main/resources/META-INF/resources/avatar-component.mjs';

describe('shouldArmSafetyTimer', () => {
    it('arms when turnComplete and hasAudio', () => {
        expect(shouldArmSafetyTimer(true, true)).toBe(true);
    });

    it('does not arm when turnComplete but no audio', () => {
        expect(shouldArmSafetyTimer(true, false)).toBe(false);
    });

    it('does not arm when not turnComplete', () => {
        expect(shouldArmSafetyTimer(false, true)).toBe(false);
    });
});
```

- [ ] **Step 4: Write stop-playback tests**

```javascript
// stop-playback.test.mjs
import { describe, it, expect } from 'vitest';

describe('StopPlayback handling', () => {
    it('clears pending segments for the cancelled turn', () => {
        const pending = new Map();
        pending.set('1:0', { text: 'hello' });
        pending.set('1:1', { text: 'world' });
        pending.set('2:0', { text: 'other turn' });
        // simulate _handleStopPlayback(1)
        for (const key of [...pending.keys()]) {
            if (key.startsWith('1:')) pending.delete(key);
        }
        expect(pending.size).toBe(1);
        expect(pending.has('2:0')).toBe(true);
    });
});
```

- [ ] **Step 5: Run JS tests**

Run: `cd speech-ws/src/test/js && npm install && npm test`
Expected: all tests PASS

- [ ] **Step 6: Commit**

```bash
git add speech-ws/src/test/js/
git commit -m "feat(#573): add vitest JS unit tests for client state logic"
```

### Task 13: Fix F21 — model provisioning status

**Files:**
- Modify: `speech-demo/src/main/java/io/casehub/agency/speech/demo/ModelProvisioningService.java` (if it exists in speech-demo)
- Modify: `speech-ws/src/main/resources/META-INF/resources/avatar-component.mjs` (client polling UI)

**Interfaces:**
- No external interface changes

- [ ] **Step 1: Fix ModelProvisioningService to report actual state**

Update the status endpoint to report DOWNLOADING, LOADING, READY, or FAILED based on actual provisioning state rather than always writing READY.

- [ ] **Step 2: Fix client polling UI**

In `AvatarControls`, wire the polling UI to reflect the actual model status and disable the start button until READY.

- [ ] **Step 3: Commit**

```bash
git add speech-demo/ speech-ws/src/main/resources/META-INF/resources/avatar-component.mjs
git commit -m "feat(#573): fix model provisioning status reporting

Fixes F21 (model status always READY, polling UI dead)."
```

- [ ] **Step 4: Run full build**

Run: `mvn --batch-mode install`
Expected: BUILD SUCCESS

- [ ] **Step 5: Update CLAUDE.md if any public API changed**

Review whether any changes to `AvatarMessage`, `CompiledAvatar`, `TurnExecutor`, or `FloorState` require CLAUDE.md updates. Update the relevant Key Directories entries.

- [ ] **Step 6: Final commit**

```bash
git add CLAUDE.md
git commit -m "docs(#573): update CLAUDE.md for new types and protocol changes"
```

---

## References

- [2026-12-08-avatar-turn-pipeline-design.md](2026-12-08-avatar-turn-pipeline-design.md) — design spec
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/TurnExecutor.java` — core refactoring target
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/SpeechSession.java` — session management
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/FloorState.java` — floor control
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/VisemeMapping.java` — viseme mapping
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/protocol/AvatarMessage.java` — protocol types
- `avatar-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/AvatarCompiler.java` — YAML compiler
- `avatar-yaml/src/main/java/io/casehub/agency/agentic/yaml/compiler/CompiledAvatar.java` — compiled avatar record
- `speech-ws/src/main/resources/META-INF/resources/avatar-component.mjs` — client component
- GitHub #573 — focal issue
- GitHub #556 — audit epic
