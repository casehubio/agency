package io.casehub.agency.speech.ws;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The vocabulary file is loaded when a connection opens. One with a section left out used to
 * throw a NullPointerException there, on every connection (casehubio/agency#559, F16).
 */
class JsonPerformanceVocabularyIncompleteTest {

    private static JsonPerformanceVocabulary load(String json) {
        return new JsonPerformanceVocabulary(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void anEmptyDocumentIsAnEmptyVocabulary() {
        var vocab = load("{}");

        assertThat(vocab.allClipNames()).isEmpty();
        assertThat(vocab.gestureTags()).isEmpty();
        assertThat(vocab.gesturePromptEntries()).isEmpty();
        assertThat(vocab.moods()).isEmpty();
        assertThat(vocab.isValidGesture("nod")).isFalse();
        assertThat(vocab.isValidMood("happy")).isFalse();
    }

    @Test
    void aVocabularyWithoutMoodsStillLoadsItsGestures() {
        var vocab = load("""
                {"clips": {"head-nod": {}},
                 "gestures": [{"tag": "nod", "description": "Nod", "promptable": true}]}
                """);

        assertThat(vocab.gestureTags()).containsExactly("nod");
        assertThat(vocab.allClipNames()).containsExactly("head-nod");
        assertThat(vocab.moods()).isEmpty();
    }

    @Test
    void aVocabularyWithoutClipsOrGesturesStillLoadsItsMoods() {
        var vocab = load("""
                {"moods": [{"name": "happy", "description": "Happy", "promptable": true}]}
                """);

        assertThat(vocab.isValidMood("happy")).isTrue();
        assertThat(vocab.gestureTags()).isEmpty();
        assertThat(vocab.allClipNames()).isEmpty();
    }

    @Test
    void aSectionExplicitlySetToNullIsTreatedAsMissing() {
        var vocab = load("{\"clips\": null, \"gestures\": null, \"moods\": null}");

        assertThat(vocab.gestureTags()).isEmpty();
        assertThat(vocab.moods()).isEmpty();
    }

    @Test
    void aGestureWithoutATagIsReportedByPosition() {
        assertThatThrownBy(() -> load("""
                {"gestures": [{"tag": "nod"}, {"description": "no tag here"}]}
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("gestures[1]")
                .hasMessageContaining("tag");
    }

    @Test
    void aMoodWithoutANameIsReportedByPosition() {
        assertThatThrownBy(() -> load("""
                {"moods": [{"description": "nameless"}]}
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("moods[0]")
                .hasMessageContaining("name");
    }

    @Test
    void aSectionOfTheWrongShapeIsReported() {
        assertThatThrownBy(() -> load("{\"gestures\": \"nod\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("gestures");
        assertThatThrownBy(() -> load("{\"clips\": [\"head-nod\"]}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("clips");
    }

    @Test
    void aDocumentThatIsNotJsonIsReported() {
        assertThatThrownBy(() -> load("not json"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
