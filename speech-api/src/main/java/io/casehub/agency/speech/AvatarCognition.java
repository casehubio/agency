package io.casehub.agency.speech;

import io.casehub.neocortex.cognition.prompt.CognitiveLifecycle;
import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

public interface AvatarCognition extends CognitiveLifecycle {

    SpeechPromptAssembler wrapAssembler(SpeechPromptAssembler base, String agentId, String tenantId,
                                        Supplier<String> subjectIdSupplier);

    /**
     * The agent takes in something said to it, before it answers. Implementations appraise
     * the message, so the emotion it produces, any regulation of it, and what has been
     * building up with this speaker are current when the prompt for the reply is assembled.
     * The default does nothing.
     *
     * @param subjectId who said it, or null when unknown
     */
    default void perceive(String agentId, String tenantId, @Nullable String subjectId, String observation) {}

    default boolean providesAffect() { return false; }

    default @Nullable Affect currentAffect(String agentId, String tenantId) { return null; }
}
