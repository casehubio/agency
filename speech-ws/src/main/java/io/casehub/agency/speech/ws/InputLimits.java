package io.casehub.agency.speech.ws;

import org.jspecify.annotations.Nullable;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a client of the avatar WebSocket is allowed to ask for. Every value a client sends that
 * reaches something costly or shared is checked here first: the LLM model (billing), the sample
 * rate (native speech-to-text), and a speaker name (an application-wide registry and the system
 * prompt).
 *
 * <p>Each {@code reject...} method returns {@code null} when the value is acceptable, or the
 * message to send back to the client when it is not. The messages never echo the rejected value.
 *
 * @param allowedLlmModels models a client may select; empty means a client may not select one
 *                         and every turn uses the server's configured model; {@link #ANY_MODEL}
 *                         means a client may select any
 * @param minSampleRate    lowest accepted capture sample rate, in Hz
 * @param maxSampleRate    highest accepted capture sample rate, in Hz
 */
public record InputLimits(Set<String> allowedLlmModels, int minSampleRate, int maxSampleRate) {

    public static final int MAX_SPEAKER_NAME_LENGTH = 64;

    /**
     * Listed as an allowed model, lets a client select any model. It is an explicit opt-out for
     * applications where the set of models is not known in advance and every client is trusted
     * with the bill, such as a demo running on a developer's machine.
     */
    public static final String ANY_MODEL = "*";

    /** No client-selected models; 8 kHz to 48 kHz. */
    public static final InputLimits DEFAULTS = new InputLimits(Set.of(), 8000, 48000);

    // \p{M} admits combining marks, which names in Devanagari, Thai and decomposed Latin need.
    private static final Pattern SPEAKER_NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} .'-]*");

    public InputLimits {
        allowedLlmModels = Set.copyOf(allowedLlmModels);
        if (minSampleRate <= 0 || maxSampleRate < minSampleRate) {
            throw new IllegalArgumentException(
                    "sample rate range must be positive and ordered: " + minSampleRate + " to " + maxSampleRate);
        }
    }

    public @Nullable String rejectSampleRate(int sampleRate) {
        if (sampleRate < minSampleRate || sampleRate > maxSampleRate) {
            return "Sample rate must be between " + minSampleRate + " and " + maxSampleRate + " Hz";
        }
        return null;
    }

    /**
     * A {@code null} or blank model means "use the server's model" and is always acceptable.
     * Clients commonly send an empty string when nothing is selected.
     */
    public @Nullable String rejectLlmModel(@Nullable String llmModel) {
        if (llmModel == null || llmModel.isBlank() || allowedLlmModels.contains(ANY_MODEL) || allowedLlmModels.contains(llmModel)) {
            return null;
        }
        return allowedLlmModels.isEmpty()
               ? "This server does not allow the client to choose the LLM model"
               : "The requested LLM model is not allowed";
    }

    /**
     * A speaker name is stored in a registry shared by every connection and is written into the
     * system prompt, so it is limited to letters, digits, spaces and {@code . ' -}, and to
     * {@value #MAX_SPEAKER_NAME_LENGTH} characters: no line breaks, no markup, nothing that can
     * close or open a section of the prompt. This bounds what a name can do; it cannot stop a
     * short sentence of plain words being offered as a name, so a prompt should still present
     * the speaker's name as data.
     */
    public @Nullable String rejectSpeakerName(@Nullable String name) {
        if (name == null
                || name.length() > MAX_SPEAKER_NAME_LENGTH
                || !name.equals(name.strip())
                || !SPEAKER_NAME.matcher(name).matches()) {
            return "Speaker name must be 1 to " + MAX_SPEAKER_NAME_LENGTH
                    + " letters, digits, spaces, or . ' - and must start with a letter or digit";
        }
        return null;
    }
}
