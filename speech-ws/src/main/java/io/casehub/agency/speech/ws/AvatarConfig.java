package io.casehub.agency.speech.ws;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.util.Optional;

@ConfigMapping(prefix = "casehub.avatar")
public interface AvatarConfig {

    @WithDefault("16000")
    int sampleRate();

    @WithDefault("2")
    int maxDestructiveness();

    Optional<String> systemPrompt();

    Optional<String> agentId();

    Optional<String> tenantId();

    @WithDefault("30")
    int proactiveTickIntervalSeconds();

    @WithDefault("false")
    boolean attentionEnabled();

    @WithDefault("30")
    int attentionSubtleSeconds();

    @WithDefault("75")
    int attentionStrongSeconds();

    @WithDefault("0.6")
    double minPlaybackRate();

    /**
     * Extra browser origins allowed to open {@code /ws/avatar}, in addition to the host that
     * serves it. Read by the default {@link SameOriginConnectionGuard}; ignored when the
     * application supplies its own {@link SpeechConnectionGuard}.
     */
    Optional<java.util.Set<String>> allowedOrigins();

    /**
     * LLM models a client may select with {@code llmModel}. Unset means a client may not select
     * a model: every turn uses the server's configured one. A lone {@code *} lets a client select
     * any model; use it only where every client is trusted with the bill.
     */
    Optional<java.util.Set<String>> allowedLlmModels();

    /** Lowest capture sample rate, in Hz, a client may start a voice session with. */
    @WithDefault("8000")
    int minSampleRate();

    /** Highest capture sample rate, in Hz, a client may start a voice session with. */
    @WithDefault("48000")
    int maxSampleRate();

    Optional<java.util.List<String>> namespaces();
}
