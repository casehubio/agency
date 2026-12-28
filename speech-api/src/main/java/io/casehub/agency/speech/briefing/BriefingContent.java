package io.casehub.agency.speech.briefing;

import java.util.Optional;

public record BriefingContent(
    String spokenText,
    BriefingPriority priority,
    Optional<ActionPrompt> prompt
) {}
