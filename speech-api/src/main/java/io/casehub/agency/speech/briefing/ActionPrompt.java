package io.casehub.agency.speech.briefing;

import java.time.Duration;
import java.util.Map;

public record ActionPrompt(
    String promptText,
    String confirmIntentName,
    Map<String, Object> toolArgs,
    Duration ttl
) {
    public ActionPrompt {
        if (ttl == null) ttl = Duration.ofSeconds(60);
    }
}
