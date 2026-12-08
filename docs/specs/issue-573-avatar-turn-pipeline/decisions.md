## D1: Testing approach

**Choice:** Both Java server-side tests AND vitest client-side unit tests
**Alternatives:**
- Server-side only — faster but no regression protection for client JS state logic
- Playwright browser E2E — high setup cost, overkill for state machine testing
- Manual only — no automated regression protection
**Rationale:** Client code has real state machine logic (turn tracking, segment completion, timer management) that's testable without a DOM. Server-side tests cover protocol contracts. Combined approach gives regression coverage on both sides without heavyweight browser automation.
**Trade-offs:** Need to set up vitest in speech-ws or speech-demo (new toolchain), but scope is narrow — only state logic, no DOM/WebSocket mocking.
**Sources:** Route issue #574 (flagged browser-side test approach as open decision), speech-ws test suite (19 existing Java test files, 0 JS tests)
**Exploration:** quick
**Status:** captured

## D2: Ordered segment delivery

**Choice:** Server-side reorder buffer — pre-allocate segment slots when sentences are split, TTS threads write into their slot, a drain loop sends to client in index order
**Alternatives:**
- Client-side reorder — duplicates ordering logic in JS, complicates end-of-turn detection
- Sequential TTS — no parallelism, increases time-to-first-audio for multi-sentence responses
**Rationale:** Keeps the client simple (segments arrive in order), preserves TTS parallelism (2-thread pool), and the server already knows the total segment count at segmentation time. The reorder buffer is a standard pattern.
**Trade-offs:** Slightly more complex server code (need to track which slots are filled and drain in order). A slow early segment blocks delivery of later ones (head-of-line blocking), but this is acceptable since audio must play in order anyway.
**Sources:** TurnExecutor.java (current 2-thread TTS pool), avatar-component.mjs (_handleAudioWithHead, _playQueue)
**Exploration:** quick
**Status:** captured

## D3: Turn cancellation mechanism

**Choice:** Server cancels in-flight TTS futures + sends explicit 'stopPlayback' message to client. Client stops queued audio and clears pending segments.
**Alternatives:**
- Server cancels, client drains naturally — old audio plays over new turn's response
- Client-only cancellation — wastes server resources, no server-side awareness
**Rationale:** Clean cut — both sides agree the old turn is dead. Server stops wasting TTS resources on cancelled turns, client immediately clears playback queue. Required for barge-in (F9) to work correctly.
**Trade-offs:** New message type in the protocol (StopPlayback). Client must handle mid-playback interruption cleanly.
**Sources:** SpeechSession.java (cancelCurrentTurn), avatar-component.mjs (no stop mechanism today), AvatarMessage.java protocol
**Exploration:** quick
**Status:** captured

## D4: Conversation history bounding

**Choice:** Sliding window of N turns in a thread-safe bounded list (e.g. ConcurrentLinkedDeque with size cap, or a synchronised circular buffer)
**Alternatives:**
- Token-budget based — more precise but adds complexity; prompt assembler already handles context windowing
- Unbounded CopyOnWriteArrayList — fixes threading but doesn't bound memory for long sessions
**Rationale:** Simple, predictable memory bound. The LLM prompt assembly already manages its own context window, so the history just needs to provide enough recent context. Failed turns that leave orphan user entries are naturally evicted.
**Trade-offs:** Very old conversation context is lost, but the prompt assembler already truncates to fit the LLM context window anyway.
**Sources:** TurnExecutor.java:42 (current ArrayList), F14 finding
**Exploration:** quick
**Status:** captured
