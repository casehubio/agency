package io.casehub.agency.speech.briefing;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;

class BriefingContentTest {

    @Test
    void constructionWithAllFields() {
        var prompt = new ActionPrompt(
            "Shall I run the playbook?",
            "confirm-flash-crash",
            Map.of("file", "flash-crash-response.yaml"),
            Duration.ofSeconds(60)
        );
        var content = new BriefingContent(
            "Flash crash detected on AAPL. Down 7% in 90 seconds.",
            BriefingPriority.INTERRUPT,
            Optional.of(prompt)
        );

        assertEquals("Flash crash detected on AAPL. Down 7% in 90 seconds.", content.spokenText());
        assertEquals(BriefingPriority.INTERRUPT, content.priority());
        assertTrue(content.prompt().isPresent());
        assertEquals(Duration.ofSeconds(60), content.prompt().get().ttl());
    }

    @Test
    void constructionWithoutActionPrompt() {
        var content = new BriefingContent(
            "Risk level is elevated.",
            BriefingPriority.QUEUE,
            Optional.empty()
        );

        assertEquals(BriefingPriority.QUEUE, content.priority());
        assertTrue(content.prompt().isEmpty());
    }

    @Test
    void actionPromptTtlDefaultsTo60Seconds() {
        var prompt = new ActionPrompt(
            "Confirm?",
            "confirm-action",
            Map.of(),
            null
        );

        assertEquals(Duration.ofSeconds(60), prompt.ttl());
    }
}
