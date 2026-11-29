package io.casehub.agency.speech.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.agency.speech.GestureEntry;
import io.casehub.agency.speech.MoodEntry;
import io.casehub.agency.speech.PerformanceVocabulary;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class JsonPerformanceVocabulary implements PerformanceVocabulary {

    private final Set<String> gestureTags;
    private final List<GestureEntry> promptEntries;
    private final Set<String> clipNames;
    private final Set<String> moodNames;
    private final List<MoodEntry> moods;

    /**
     * Reads a vocabulary document with up to three sections: {@code clips} (an object keyed by
     * clip name), {@code gestures} (an array of objects with a {@code tag}) and {@code moods}
     * (an array of objects with a {@code name}). A section that is absent or null is empty.
     *
     * @throws IllegalArgumentException if the document is not JSON, a section has the wrong
     *                                  shape, or an entry lacks its {@code tag} or {@code name};
     *                                  the message says which
     */
    public JsonPerformanceVocabulary(InputStream json) {
        var mapper = new ObjectMapper();
        try (json) {
            var root = mapper.readTree(json);

            var clips = new HashSet<String>();
            var clipsNode = section(root, "clips");
            if (clipsNode != null) {
                if (!clipsNode.isObject()) {
                    throw new IllegalArgumentException("Invalid vocabulary JSON: 'clips' must be an object");
                }
                clipsNode.fieldNames().forEachRemaining(clips::add);
            }
            this.clipNames = Set.copyOf(clips);

            var gestureList = new ArrayList<GestureEntry>();
            var tags = new HashSet<String>();
            int index = 0;
            for (var node : entries(root, "gestures")) {
                var tag = required(node, "tag", "gestures", index++);
                tags.add(tag);
                gestureList.add(new GestureEntry(
                        tag,
                        node.hasNonNull("description") ? node.get("description").asText() : "",
                        node.has("promptable") && node.get("promptable").asBoolean()));
            }
            this.gestureTags = Set.copyOf(tags);
            this.promptEntries = List.copyOf(gestureList);

            var moodList = new ArrayList<MoodEntry>();
            var mNames = new HashSet<String>();
            index = 0;
            for (var node : entries(root, "moods")) {
                var name = required(node, "name", "moods", index++);
                mNames.add(name);
                moodList.add(new MoodEntry(
                        name,
                        node.hasNonNull("description") ? node.get("description").asText() : "",
                        node.has("promptable") && node.get("promptable").asBoolean()));
            }
            this.moodNames = Set.copyOf(mNames);
            this.moods = List.copyOf(moodList);
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid vocabulary JSON", e);
        }
    }

    /** The named section, or {@code null} when the document does not have one. */
    private static com.fasterxml.jackson.databind.JsonNode section(
            com.fasterxml.jackson.databind.JsonNode root, String name) {
        var node = root == null ? null : root.get(name);
        return node == null || node.isNull() ? null : node;
    }

    private static Iterable<com.fasterxml.jackson.databind.JsonNode> entries(
            com.fasterxml.jackson.databind.JsonNode root, String name) {
        var node = section(root, name);
        if (node == null) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("Invalid vocabulary JSON: '" + name + "' must be an array");
        }
        return node;
    }

    private static String required(com.fasterxml.jackson.databind.JsonNode entry, String field,
                                   String sectionName, int index) {
        var value = entry.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException("Invalid vocabulary JSON: " + sectionName + "[" + index
                    + "] has no '" + field + "'");
        }
        return value.asText();
    }

    @Override
    public Set<String> gestureTags() {
        return gestureTags;
    }

    @Override
    public boolean isValidGesture(String tag) {
        return gestureTags.contains(tag);
    }

    @Override
    public List<GestureEntry> gesturePromptEntries() {
        return promptEntries;
    }

    @Override
    public Set<String> allClipNames() {
        return clipNames;
    }

    @Override
    public List<MoodEntry> moods() {
        return moods;
    }

    @Override
    public boolean isValidMood(String mood) {
        return moodNames.contains(mood);
    }
}
