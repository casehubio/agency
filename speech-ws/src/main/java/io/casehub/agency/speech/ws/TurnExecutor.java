package io.casehub.agency.speech.ws;

import io.casehub.agency.agentic.yaml.compiler.CompiledSpeechPipeline;
import io.casehub.agency.speech.ConversationTurn;
import io.casehub.agency.speech.SpeechPromptAssembler;
import io.casehub.agency.speech.ws.protocol.AvatarMessage;
import io.casehub.agency.speech.ws.protocol.Cue;
import io.casehub.agency.speech.ws.protocol.MessageCodec;
import io.casehub.agency.speech.ws.protocol.TurnOrigin;
import io.casehub.connectors.voice.model.SynthesisOptions;
import io.casehub.connectors.voice.model.TextMark;
import io.casehub.connectors.voice.spi.TextToSpeech;
import io.casehub.eidos.api.AssembledPrompt;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

public class TurnExecutor implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger("turn-executor");
    private static final long EXPIRY_BUFFER_MS = 5000;
    private static final long MS_PER_CHAR = 80;

    private final SpeechPromptAssembler assembler;
    private final @Nullable Function<AssembledPrompt, String> responseGenerator;
    private final SpeechSession.@Nullable StreamingResponseGenerator streamingGenerator;
    private final TextToSpeech defaultTts;
    private final Map<String, TextToSpeech> ttsModels;
    private final Consumer<String> textSink;
    private final Consumer<byte[]> binarySink;
    private final UtteranceSegmenter segmenter;
    private final FloorState floorState;
    private final @Nullable Consumer<String> onResponse;
    private final CompiledSpeechPipeline pipeline;

    private final BoundedHistory history = new BoundedHistory(DEFAULT_HISTORY_CAPACITY);
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("turn-executor").factory());
    private final ExecutorService ttsExecutor = Executors.newFixedThreadPool(2,
                                                                             Thread.ofVirtual().name("tts-pipeline-", 0).factory());


    private static final int DEFAULT_HISTORY_CAPACITY = 50;

    private int turnSeq;
    private double minPlaybackRate = 0.6;
    private volatile @Nullable CancellationToken activeCancellationToken;
    private volatile @Nullable SegmentBuffer activeSegmentBuffer;
    private java.util.concurrent.@Nullable Future<?> currentTurnFuture;
    private @Nullable String proactiveVoice;

    public TurnExecutor(SpeechPromptAssembler assembler,
                        @Nullable Function<AssembledPrompt, String> responseGenerator,
                        SpeechSession.@Nullable StreamingResponseGenerator streamingGenerator,
                        TextToSpeech defaultTts,
                        Map<String, TextToSpeech> ttsModels,
                        Consumer<String> textSink,
                        Consumer<byte[]> binarySink,
                        UtteranceSegmenter segmenter,
                        FloorState floorState,
                        @Nullable Consumer<String> onResponse,
                        CompiledSpeechPipeline pipeline) {
        this.assembler = assembler;
        this.responseGenerator = responseGenerator;
        this.streamingGenerator = streamingGenerator;
        this.defaultTts = defaultTts;
        this.ttsModels = ttsModels;
        this.textSink = textSink;
        this.binarySink = binarySink;
        this.segmenter = segmenter;
        this.floorState = floorState;
        this.onResponse = onResponse;
        this.pipeline = pipeline;
    }

    void setMinPlaybackRate(double rate) { this.minPlaybackRate = rate; }

    void setProactiveVoice(@Nullable String voiceId) { this.proactiveVoice = voiceId; }

    public java.util.concurrent.Future<?> executeUserTurn(UserTurn turn) {
        cancelCurrentTurn();
        var token = new CancellationToken();
        activeCancellationToken = token;
        var future = executor.submit(() -> processUserTurn(turn, token));
        currentTurnFuture = future;
        return future;
    }

    public void cancelCurrentTurn() {
        var token = activeCancellationToken;
        if (token != null && !token.isCancelled()) {
            token.cancel();
            int seq = turnSeq;
            if (seq > 0) {
                send(new AvatarMessage.StopPlayback(seq));
            }
        }
        var buffer = activeSegmentBuffer;
        if (buffer != null) {
            buffer.cancelRemaining();
        }
        var f = currentTurnFuture;
        if (f != null) {
            f.cancel(true);
        }
    }

    public void enqueueProactiveTurn(String content, long evaluatedAt) {
        executor.submit(() -> processProactiveTurn(content, evaluatedAt));
    }

    int historySize() { return history.size(); }

    @Nullable String lastAssistantText() {
        return history.lastAssistantText();
    }


    @Override
    public void close() {
        executor.shutdownNow();
        ttsExecutor.shutdownNow();
    }

    private void processUserTurn(UserTurn turn, CancellationToken token) {
        floorState.onTurnStart();
        int currentTurnSeq = ++turnSeq;
        int[] segmentIndex = {0};
        var estimatedAudioMs = new java.util.concurrent.atomic.AtomicLong();

        try {
            AssembledPrompt prompt = assemblePrompt(turn);
            history.add(new ConversationTurn("user", turn.cleanText(), turn.speakerLabel()));
            TextToSpeech tts = resolveTts(turn.ttsModel());

            String responseText;
            if (streamingGenerator != null) {
                var allSegments = new java.util.ArrayList<ParsedSegment>();
                responseText = streamingGenerator.generate(prompt, sentence -> {
                    if (token.isCancelled()) return;
                    String filtered = pipeline.postLlmChain().apply(sentence);
                    allSegments.addAll(segmenter.segment(filtered));
                });

                if (!token.isCancelled() && !allSegments.isEmpty()) {
                    var buffer = new SegmentBuffer(allSegments.size());
                    activeSegmentBuffer = buffer;
                    segmentIndex[0] = allSegments.size();
                    for (int i = 0; i < allSegments.size(); i++) {
                        int idx = i;
                        var seg = allSegments.get(i);
                        ttsExecutor.submit(() -> {
                            if (token.isCancelled()) return;
                            buffer.submit(idx, () ->
                                    synthesiseAndSendSegment(tts, seg, currentTurnSeq, idx, estimatedAudioMs, token));
                        });
                    }
                    buffer.drainInOrder(token);
                }
            } else if (responseGenerator != null) {
                responseText = responseGenerator.apply(prompt);
                if (responseText != null && !token.isCancelled()) {
                    String filtered = pipeline.postLlmChain().apply(responseText);
                    var segments = segmenter.segment(filtered);
                    segmentIndex[0] = segments.size();
                    var buffer = new SegmentBuffer(segments.size());
                    activeSegmentBuffer = buffer;
                    for (int i = 0; i < segments.size(); i++) {
                        int idx = i;
                        var seg = segments.get(i);
                        ttsExecutor.submit(() -> {
                            if (token.isCancelled()) return;
                            buffer.submit(idx, () ->
                                    synthesiseAndSendSegment(tts, seg, currentTurnSeq, idx, estimatedAudioMs, token));
                        });
                    }
                    buffer.drainInOrder(token);
                }
            } else {
                send(new AvatarMessage.Error("No LLM provider configured"));
                responseText = null;
            }

            if (responseText != null) {
                history.add(new ConversationTurn("assistant", responseText));
                if (onResponse != null) { onResponse.accept(responseText); }
            }
        } catch (Exception e) {
            if (!token.isCancelled()) {
                send(new AvatarMessage.Error(e.getMessage()));
            }
        } finally {
            boolean cancelled = token.isCancelled();
            activeSegmentBuffer = null;
            long expiresAt = System.currentTimeMillis()
                             + (long) (estimatedAudioMs.get() / minPlaybackRate) + EXPIRY_BUFFER_MS;
            floorState.onTurnComplete(currentTurnSeq, expiresAt);
            floorState.onTurnEnd();
            send(new AvatarMessage.TurnComplete(currentTurnSeq, segmentIndex[0],
                                                TurnOrigin.USER, cancelled));
        }
    }

    private void processProactiveTurn(String content, long evaluatedAt) {
        if (floorState.shouldSuppressProactive()) {
            LOG.log(System.Logger.Level.DEBUG, "Proactive turn suppressed — floor busy");
            return;
        }
        if (floorState.lastUserActivity() > evaluatedAt) {
            LOG.log(System.Logger.Level.DEBUG,
                    "Proactive turn dropped — user activity after evaluation");
            return;
        }

        floorState.onTurnStart();
        int currentTurnSeq = ++turnSeq;
        int[] segmentIndex = {0};
        var estimatedAudioMs = new java.util.concurrent.atomic.AtomicLong();

        try {
            TextToSpeech tts = resolveTts(proactiveVoice);
            var segments = segmenter.segment(content);
            for (var seg : segments) {
                synthesiseAndSendSegment(tts, seg, currentTurnSeq, segmentIndex[0]++, estimatedAudioMs, new CancellationToken());
            }
            history.add(new ConversationTurn("assistant", content));
        } catch (Exception e) {
            send(new AvatarMessage.Error(e.getMessage()));
        } finally {
            long expiresAt = System.currentTimeMillis()
                    + (long) (estimatedAudioMs.get() / minPlaybackRate) + EXPIRY_BUFFER_MS;
            floorState.onTurnComplete(currentTurnSeq, expiresAt);
            floorState.onTurnEnd();
            send(new AvatarMessage.TurnComplete(currentTurnSeq, segmentIndex[0],
                    TurnOrigin.PROACTIVE));
        }
    }

    private void synthesiseAndSendSegment(TextToSpeech tts, ParsedSegment seg,
                                          int currentTurnSeq, int index,
                                          java.util.concurrent.atomic.AtomicLong estimatedAudioMs, CancellationToken token) {
        String text = pipeline.postSegmenterChain().apply(seg.cleanText());
        estimatedAudioMs.addAndGet(text.length() * MS_PER_CHAR);
        try {
            if (token.isCancelled()) return;
            if (tts instanceof io.casehub.connectors.voice.spi.StreamingTextToSpeech streamingTts) {
                long estimatedMs = text.length() * MS_PER_CHAR;
                var  visemes     = VisemeMapping.estimateFromText(text, estimatedMs);
                var  timedCues   = estimateMarkTiming(seg.cues(), text.length(), estimatedMs);
                send(new AvatarMessage.Segment(currentTurnSeq, index, text,
                                               true, visemes, timedCues));
                byte[][] lastChunk = {null};
                streamingTts.synthesiseStreaming(text,
                                                 new SynthesisOptions(null, null, "wav", false),
                                                 chunk -> {
                                                     if (token.isCancelled()) return;
                                                     if (lastChunk[0] != null) {
                                                         sendAudioFrame(lastChunk[0], currentTurnSeq, index, false);
                                                     }
                                                     lastChunk[0] = chunk;
                                                 });
                if (lastChunk[0] != null && !token.isCancelled()) {
                    sendAudioFrame(lastChunk[0], currentTurnSeq, index, true);
                }
            } else {
                var marks = buildTextMarks(seg.cues(), text.length());
                var synthesis = tts.synthesise(text,
                                               new SynthesisOptions(null, null, "wav", true, marks));
                var visemes   = VisemeMapping.convert(synthesis.phonemes());
                var timedCues = applyMarkTiming(seg.cues(), synthesis.marks());
                send(new AvatarMessage.Segment(currentTurnSeq, index, text,
                                               true, visemes, timedCues));
                sendAudioFrame(synthesis.audioData(), currentTurnSeq, index, true);
            }
        } catch (Exception e) {
            if (!token.isCancelled()) {
                send(new AvatarMessage.Segment(currentTurnSeq, index, text,
                                               false, List.of(), List.of()));
                send(new AvatarMessage.Error("TTS failed for segment " + index
                                             + ": " + e.getMessage()));
            }
        }
    }

    private void sendAudioFrame(byte[] audioData, int turnSeq, int segmentIndex, boolean isFinal) {
        var buf = java.nio.ByteBuffer.allocate(8 + audioData.length)
                                     .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        buf.put((byte) 1);
        buf.put((byte) (isFinal ? 1 : 0));
        buf.putShort((short) segmentIndex);
        buf.putInt(turnSeq);
        buf.put(audioData);
        binarySink.accept(buf.array());
    }


    private AssembledPrompt assemblePrompt(UserTurn turn) {
        AssembledPrompt prompt = assembler.assemble(turn.cleanText(), history.snapshot());
        if (turn.llmModel() != null) {
            prompt = new AssembledPrompt(prompt.systemPrompt(), prompt.userMessage(),
                    turn.llmModel());
        }
        return prompt;
    }

    private TextToSpeech resolveTts(@Nullable String modelKey) {
        if (modelKey != null && ttsModels.containsKey(modelKey)) {
            return ttsModels.get(modelKey);
        }
        return defaultTts;
    }

    private void send(AvatarMessage msg) {
        textSink.accept(MessageCodec.encode(msg));
    }

    private static List<TextMark> buildTextMarks(List<Cue> cues, int textLength) {
        var marks = new ArrayList<TextMark>();
        for (int i = 0; i < cues.size(); i++) {
            int offset = cueCharOffset(cues.get(i));
            if (offset >= 0) {
                marks.add(new TextMark("cue-" + i, Math.min(offset, textLength)));
            }
        }
        return marks;
    }

    static List<Cue> estimateMarkTiming(List<Cue> cues, int textLength, long estimatedDurationMs) {
        if (cues.isEmpty() || textLength == 0) return cues;
        var result = new ArrayList<Cue>(cues.size());
        for (var cue : cues) {
            int charOffset = cueCharOffset(cue);
            if (charOffset >= 0) {
                long offsetMs = (long) charOffset * estimatedDurationMs / textLength;
                result.add(withOffsetMs(cue, offsetMs));
            } else {
                result.add(cue);
            }
        }
        return result;
    }

    private static List<Cue> applyMarkTiming(List<Cue> cues,
                                              List<io.casehub.connectors.voice.model.MarkTiming> marks) {
        if (marks.isEmpty()) return cues;
        var timingMap = new java.util.HashMap<String, Long>();
        for (var mt : marks) timingMap.put(mt.id(), mt.offsetMs());
        var result = new ArrayList<Cue>(cues.size());
        for (int i = 0; i < cues.size(); i++) {
            Long timing = timingMap.get("cue-" + i);
            if (timing != null) {
                result.add(withOffsetMs(cues.get(i), timing));
            } else {
                result.add(cues.get(i));
            }
        }
        return result;
    }

    private static Cue withOffsetMs(Cue cue, long offsetMs) {
        return switch (cue) {
            case Cue.GestureCue g -> new Cue.GestureCue(g.tag(), offsetMs, g.charOffset());
            case Cue.MoodCue m -> new Cue.MoodCue(m.mood(), offsetMs, m.charOffset());
        };
    }

    private static int cueCharOffset(Cue cue) {
        return switch (cue) {
            case Cue.GestureCue g -> g.charOffset();
            case Cue.MoodCue m -> m.charOffset();
        };
    }
}
