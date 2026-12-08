# Avatar Turn Pipeline — Ordered, Interruptible, Bounded

**Issue:** casehubio/agency#573
**Epic:** casehubio/agency#556
**Date:** 2026-12-08

## Problem

The avatar speech pipeline has 21 audit findings across server and client code. Segments play out of order, turns block the WebSocket callback thread, conversation history is an unsynchronised unbounded `ArrayList`, endpoint detection and barge-in are defined in YAML but never wired, and the client's end-of-turn detection depends on markers that aren't always present.

The root cause is that `TurnExecutor` mixes per-turn state with per-session state, runs turns on the caller's thread (or blocks until the executor finishes), and has no ordered emission mechanism for TTS segments synthesised in parallel.

## Design

### Core Concept: Per-Turn State Object

Introduce a `Turn` class that owns all state for a single turn execution. `TurnExecutor` holds at most one active `Turn`. Starting a new turn cancels the previous one cooperatively.

### Component Changes

#### 1. `Turn` (new — `speech-ws`)

A per-turn state object created when a user or proactive turn begins.

**Fields:**
- `turnSeq` (int) — monotonic sequence number
- `cancellationToken` (`CancellationToken`) — checked by TTS tasks before each synthesis step
- `segmentBuffer` (`SegmentBuffer`) — pre-allocated slots for ordered delivery
- `speakerName` (String, nullable) — identified speaker for this turn
- `voiceId` (String) — TTS voice for this turn (fixes F17: proactive turns pass configured voice)
- `completion` (`CompletableFuture<Void>`) — signals when the turn finishes (all segments drained or cancelled)

**Lifecycle:**
1. Created by `TurnExecutor` when a turn begins
2. Sentence segmentation determines the slot count → `segmentBuffer` is sized
3. TTS tasks submit completed segments into their pre-allocated slot
4. A drain loop sends filled slots to the client in index order
5. Cancelled by the next turn's creation, or completes when all slots are drained

#### 2. `CancellationToken` (new — `speech-ws`)

Replaces the shared volatile `turnCancelled` on `TurnExecutor`.

```java
public final class CancellationToken {
    private volatile boolean cancelled;
    public void cancel() { cancelled = true; }
    public boolean isCancelled() { return cancelled; }
    public void throwIfCancelled() {
        if (cancelled) throw new TurnCancelledException();
    }
}
```

Each `Turn` has its own token. TTS tasks check it before synthesis. The token is passed through to in-flight `CompletableFuture` chains and used to cancel them.

#### 3. `SegmentBuffer` (new — `speech-ws`)

Pre-allocated buffer for ordered segment delivery.

**Behaviour:**
- Constructed with a fixed slot count (number of sentences)
- `submit(int index, SegmentData data)` — fills a slot; thread-safe
- `drain(WebSocketConnection, CancellationToken)` — sends filled slots to the client in order. Blocks briefly when the next slot isn't ready. Exits when all slots are sent or the token is cancelled.

The drain runs on a dedicated virtual thread per turn (not the turn executor thread, which must stay free for new turn submissions). Head-of-line blocking is acceptable because audio must play in order.

**Implementation:** An array of `CompletableFuture<SegmentData>` created at construction. TTS tasks complete their future. The drain loop calls `get()` on each future in order, sending the segment to the client as each completes.

#### 4. `TurnExecutor` refactoring

**History (F14):** Replace `ArrayList<ConversationTurn>` with `BoundedHistory` — a thread-safe sliding window backed by `ArrayDeque` and `ReadWriteLock`. Configurable capacity (default 50 turns). Failed turns that add a user entry without an assistant entry are cleaned up: `addAssistantTurn()` is called even on failure (with an error marker or the partial response), so orphan entries don't accumulate.

**Turn management:** Hold at most one `Turn activeTurn`. `startTurn()`:
1. If `activeTurn` exists and is not complete: cancel it (token + TTS futures), send `StopPlayback` to client
2. Create new `Turn` with incremented `turnSeq`
3. Submit turn execution to the single-thread executor

**Non-blocking submission (F7):** Remove `executeUserTurnBlocking()`. Both `executeUserTurn()` and `enqueueProactiveTurn()` return immediately after submitting to the executor. `SpeechSession.handleStop()` and `handleText()` no longer block the WS callback thread.

**Cue offsets (F10):** When building `Cue` objects for a segment, subtract the segment's start offset from the absolute char offset. This is done in `synthesiseAndSendSegment()` where the per-segment text is already known.

**Proactive voice (F17):** `processProactiveTurn()` passes the configured voice from `FloorState` or `AvatarConfig` instead of `null` to `resolveTts()`.

#### 5. `BoundedHistory` (new — `speech-ws`)

Thread-safe bounded conversation history.

```java
public final class BoundedHistory {
    private final ArrayDeque<ConversationTurn> turns;
    private final int capacity;
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    public void addUserTurn(ConversationTurn turn) { ... }
    public void addAssistantTurn(ConversationTurn turn) { ... }
    public List<ConversationTurn> snapshot() { ... } // read lock, defensive copy
    public int size() { ... }
}
```

Write operations take the write lock and evict the oldest entry when capacity is reached. Read operations (`snapshot()`, `size()`) take the read lock. All existing callers — turn executor, proactive thread, WS callback — are safe without synchronisation at call sites.

#### 6. `FloorState` changes

**Server-side expiry (F11):** Add `scheduleExpiry(long timeoutMs, Runnable onExpire)` using a `ScheduledExecutorService`. When a turn finishes and sets unacknowledged state, the expiry timer starts. If `playbackComplete` arrives, the timer is cancelled. If the timer fires, `expireUnacknowledged()` is called automatically. Configurable timeout (default 15s — longer than the client's safety timer to give it priority).

**Attention false start (F18):** Initialise `lastUserActivityMs` to `System.currentTimeMillis()` in the constructor, not 0. This prevents `SilenceAttentionPolicy` from seeing an enormous silence immediately after connect.

#### 7. `SpeechSession` changes

**Non-blocking turns (F7):** `handleStop()` and `handleText()` call `turnExecutor.executeUserTurn()` (non-blocking) instead of `executeUserTurnBlocking()`. The WS callback thread returns immediately.

**Speaker identity (F8):** The subject supplier passed to cognition must reference the final `SpeechSession` instance, not the intermediate one that's discarded when wrapping the assembler. Fix: build the `SpeechSession` once with all wiring, then apply cognition wrapping to the assembler without creating a new session object. Alternatively, use a mutable holder that the session updates, so the supplier always reads the current value.

**STT polling race (F15):** The polling loop in `startPolling()` wraps the body in try-catch for `RuntimeException`, logging and continuing on non-fatal errors. The stream-close race is handled by checking `stream.isClosed()` before `segmentResult()`, and by catching the specific exception that Whisper throws on a closed stream.

#### 8. Endpoint Detection and Barge-In Wiring (F9)

The epic rule requires: "unwired surface is wired, not deleted."

**`AvatarCompiler.compileStt()`:** Read `spec.endpointDetection()` and `spec.interrupt()`. Populate new fields on `CompiledAvatar`:
- `endpointDetectionConfig` — `EndpointDetectionSpec` (enabled, silenceThresholdMs, minSpeechMs)
- `interruptConfig` — `InterruptSpec` (enabled, cannedResponses, preSynthesise)

**`CompiledAvatar`:** Add fields for `EndpointDetectionSpec` and `InterruptSpec` (both nullable — absent when YAML doesn't declare them).

**`AvatarRecorder`:** Extract `EndpointDetectionSpec` and `InterruptSpec` from `CompiledAvatar` as optional CDI beans.

**`SpeechWebSocket.onOpen()`:** If `EndpointDetectionSpec` is present and enabled, construct an `EndpointDetectionPolicy` from the spec and call `session.withEndpointPolicy()`. If `InterruptSpec` is present and enabled, pre-synthesise canned responses (if `preSynthesise` is true) and call `session.withCannedResponses()`.

**Dormant code fixes within `SpeechSession.startPolling()`:**
- Shared cancel flag → each turn has its own `CancellationToken` (already fixed by the Turn refactoring)
- Unawaited TTS cancel → `Turn.cancel()` cancels the TTS futures via `CancellationToken` and waits for the drain to stop before proceeding
- Client never stops audio → new `StopPlayback` message (already part of the cancellation design)
- Whisper incompatibility → check `StreamingSpeechToText` capabilities; if the STT backend doesn't support streaming segment results, endpoint detection falls back to silence detection only (using VAD from the audio stream) with a warning log

#### 9. `VisemeMapping` Fixes (F12, F13)

**Missing phonemes (F12):** Add mappings for:
- `h` → `PP` (or `kk` depending on IPA convention)
- `j` → `I` (palatal approximant → near-close front)
- `ɡ` → `kk` (voiced velar plosive)
- `ɜ` → `E` (open-mid central → open-mid front)
- `ɚ` → `E` (rhotic schwa)
- `ɐ` → `aa` (near-open central)
- `ɾ` → `RR` (alveolar tap)
- Stress marks (`ˈ`, `ˌ`) and length marks (`ː`) → skip (not phonemes, no viseme)
- Affricates: review and fix entries that can never match due to multi-character handling

**Min duration fix (F13):** `enforceMinDuration` currently limits extension to `frames.get(i+1).startMs()`, which is zero extra when frames are contiguous. Fix: when the frame is shorter than the minimum and the next frame starts at or before the extended end time, shift subsequent frames forward to make room. This cascading shift preserves the total timeline integrity.

#### 10. Client-Side Fixes (avatar-component.mjs)

**End-of-audio detection (F2):** Decouple segment completion tracking from viseme presence. When an `isFinal` audio frame arrives for a segment index, mark that segment as played regardless of whether `r.words` was set. The marker callback that fires at `audioBuf.duration` already works for the no-head path; for the TalkingHead path, register a completion callback on `speakAudio()` that doesn't depend on `r.words`.

**Safety timer (F3):** Change the timer logic:
- Arm the safety timer only when `_turnComplete` is true AND at least one segment has `hasAudio`
- Cancel the timer when `_checkTurnFinished()` fires naturally
- Use a longer timeout (20s) as a genuine safety net, not a primary mechanism
- Guard against duplicate `playbackComplete` sends (idempotent flag per turn)

**StopPlayback handling (new):** When a `stopPlayback` message arrives:
- Clear `_pendingSegments` for that turnSeq
- If TalkingHead: call `this._head.stopSpeaking()` (if API exists) or let it drain naturally
- If no head: clear `_playQueue`, stop current `AudioBufferSourceNode`
- Reset turn state for that turn
- Do NOT send `playbackComplete` for cancelled turns

**Disconnect/reconnect (F19):**
- On disconnect: stop mic stream (`mediaStream.getTracks().forEach(t => t.stop())`)
- On `sendBinary()`: add `readyState` guard (match `sendText()`)
- On reconnect: call `_resetTurnState()` to clear stale segment tracking

**Speed control (F20):** When TalkingHead is loaded, check if its API supports playback rate. If yes, pipe speed changes through it. If not, document the limitation in a comment and disable the speed slider when 3D head mode is active.

**Model status (F21):** Fix `ModelProvisioningService` to report actual provisioning state (DOWNLOADING, LOADING, READY, FAILED). Wire the client polling UI to show these states and disable the start button until READY.

#### 11. Protocol: `StopPlayback` Message

Add `StopPlayback` to the `AvatarMessage` sealed hierarchy:

```java
record StopPlayback(int turnSeq) implements AvatarMessage {}
```

Serialised as `{"type":"stopPlayback","turnSeq":N}`. Sent by the server when a turn is cancelled (new user turn arriving, explicit stop, or barge-in). Client handles it by clearing all pending state for that turn sequence.

### Test Strategy

#### Java Tests (JUnit 5 + Mockito)

| Test class | What it covers |
|-----------|---------------|
| `CancellationTokenTest` | Cancel semantics, `throwIfCancelled`, thread visibility |
| `SegmentBufferTest` | Slot filling out of order, in-order drain, cancellation mid-drain, timeout |
| `BoundedHistoryTest` | Thread safety (concurrent reads/writes), eviction at capacity, snapshot isolation |
| `TurnTest` | Full turn lifecycle: segment emission order, cancellation, `StopPlayback` emission |
| `TurnExecutorTest` (extend) | Non-blocking submission, turn replacement cancels previous, proactive voice selection, cue offset correction |
| `FloorStateTest` (extend) | Server-side expiry timer fires, expiry cancelled on `playbackComplete`, `lastUserActivityMs` initialisation |
| `SpeechSessionTest` (extend) | Non-blocking `handleStop`/`handleText`, speaker identity reaches cognition, STT polling resilience |
| `VisemeMappingTest` (extend) | Missing phoneme mappings, stress/length mark handling, min-duration with contiguous frames |
| `AvatarCompilerTest` (extend) | `endpointDetection` and `interrupt` specs extracted into `CompiledAvatar` |

#### JS Tests (vitest)

| Test file | What it covers |
|-----------|---------------|
| `turn-state.test.mjs` | `_checkTurnFinished` logic: all segments reported → true; missing segments → false; no-audio segments skipped |
| `turn-reset.test.mjs` | `_resetTurnState` clears all tracking; reconnect triggers reset |
| `safety-timer.test.mjs` | Timer arms only after `turnComplete` + hasAudio segments; cancels on natural completion; guard against duplicate `playbackComplete` |
| `stop-playback.test.mjs` | `StopPlayback` message clears pending segments, stops audio, doesn't send `playbackComplete` |

The JS tests target extracted pure functions and state logic from `avatar-component.mjs`. No DOM, no WebSocket, no TalkingHead dependency. Functions that mix state logic with DOM interaction are refactored to separate the state decision from the DOM effect.

### Finding Coverage

Every finding maps to a component change and at least one test:

| Finding | Component | Test |
|---------|-----------|------|
| F1 (segment ordering) | `SegmentBuffer`, `Turn` | `SegmentBufferTest`, `TurnTest` |
| F2 (end-of-audio detection) | `avatar-component.mjs` | `turn-state.test.mjs` |
| F3 (safety timer) | `avatar-component.mjs` | `safety-timer.test.mjs` |
| F7 (blocking WS callback) | `SpeechSession`, `TurnExecutor` | `SpeechSessionTest`, `TurnExecutorTest` |
| F8 (speaker identity) | `SpeechSession`, `SpeechWebSocket` | `SpeechSessionTest` |
| F9 (endpoint/barge-in wiring) | `AvatarCompiler`, `CompiledAvatar`, `SpeechWebSocket`, `SpeechSession` | `AvatarCompilerTest`, `SpeechSessionTest` |
| F10 (cue offsets) | `TurnExecutor` | `TurnExecutorTest` |
| F11 (proactive expiry) | `FloorState` | `FloorStateTest` |
| F12 (missing phonemes) | `VisemeMapping` | `VisemeMappingTest` |
| F13 (min duration) | `VisemeMapping` | `VisemeMappingTest` |
| F14 (history threading) | `BoundedHistory` | `BoundedHistoryTest` |
| F15 (STT polling race) | `SpeechSession` | `SpeechSessionTest` |
| F17 (proactive voice) | `TurnExecutor` | `TurnExecutorTest` |
| F18 (attention false start) | `FloorState` | `FloorStateTest` |
| F19 (client disconnect) | `avatar-component.mjs` | `turn-reset.test.mjs` |
| F20 (speed control) | `avatar-component.mjs` | manual / documented limitation |
| F21 (model status) | `ModelProvisioningService`, `avatar-component.mjs` | manual |

### Batch Order

The findings decompose into batches that respect dependencies:

1. **Foundation** — `CancellationToken`, `SegmentBuffer`, `BoundedHistory`, `Turn`, `StopPlayback` message type. These are new types with no existing code dependency.
2. **Server core** — `TurnExecutor` refactoring (non-blocking, per-turn state, ordered emission, cue offsets, proactive voice). Depends on batch 1.
3. **Session & floor** — `SpeechSession` (non-blocking turns, speaker identity, STT polling), `FloorState` (expiry timer, activity init). Depends on batch 2.
4. **YAML wiring** — `AvatarCompiler`, `CompiledAvatar`, `AvatarRecorder`, `SpeechWebSocket` wiring for endpoint detection and barge-in. Independent of batches 2-3.
5. **Viseme fixes** — `VisemeMapping` phoneme and min-duration fixes. Independent.
6. **Client fixes** — `avatar-component.mjs` (end-of-audio, safety timer, StopPlayback, disconnect, speed, model status). Depends on batch 1 (StopPlayback protocol).
7. **JS test setup** — vitest configuration, test extraction, test writing. Depends on batch 6.

## References

- casehubio/agency#573 — issue with all 21 findings
- casehubio/agency#574 — route issue (placed #573 last for browser-side test decision)
- casehubio/agency#556 — audit epic
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/TurnExecutor.java` — current turn execution
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/SpeechSession.java` — session management
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/SpeechWebSocket.java` — WebSocket entry point
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/FloorState.java` — floor control state
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/VisemeMapping.java` — IPA-to-Oculus mapping
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/UtteranceSegmenter.java` — sentence splitting
- `speech-ws/src/main/resources/META-INF/resources/avatar-component.mjs` — client component
- `avatar-yaml/src/main/java/io/casehub/agency/agentic/yaml/AvatarCompiler.java` — YAML compiler
- `speech-ws/src/main/java/io/casehub/agency/speech/ws/protocol/AvatarMessage.java` — protocol types
- `connectors-voice-spi` (external) — `EndpointDetectionPolicy`, STT SPIs
