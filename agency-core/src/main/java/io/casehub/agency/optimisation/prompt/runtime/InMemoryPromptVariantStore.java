package io.casehub.agency.optimisation.prompt.runtime;

import io.casehub.agency.optimisation.prompt.PromptVariant;
import io.casehub.agency.optimisation.prompt.PromptVariantStore;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class InMemoryPromptVariantStore implements PromptVariantStore {

    private final Map<String, List<PromptVariant>> history = new ConcurrentHashMap<>();
    private final Map<String, Map<String, PromptVariant>> activeSlots = new ConcurrentHashMap<>();

    @Override
    public void store(PromptVariant variant) {
        history.computeIfAbsent(variant.signatureId(), k -> new CopyOnWriteArrayList<>()).add(variant);
    }

    @Override
    public @Nullable PromptVariant getActive(String signatureId, String variantSlot) {
        var slots = activeSlots.get(signatureId);
        return slots != null ? slots.get(variantSlot) : null;
    }

    @Override
    public List<PromptVariant> getHistory(String signatureId, int limit) {
        var entries  = history.getOrDefault(signatureId, List.of());
        var snapshot = new ArrayList<>(entries);
        int from     = Math.max(0, snapshot.size() - limit);
        var result   = new ArrayList<>(snapshot.subList(from, snapshot.size()));
        Collections.reverse(result);
        return List.copyOf(result);
    }

    @Override
    public void activate(String signatureId, @Nullable String variantId, String variantSlot) {
        if (variantId == null) {
            var slots = activeSlots.get(signatureId);
            if (slots != null) {slots.remove(variantSlot);}
            return;
        }
        var entries  = history.getOrDefault(signatureId, List.of());
        var snapshot = new ArrayList<>(entries);
        var variant = snapshot.stream()
                              .filter(v -> v.variantId().equals(variantId))
                              .reduce((a, b) -> b)
                              .orElseThrow(() -> new IllegalArgumentException(
                                      "Unknown variant: " + variantId + " for signature: " + signatureId));
        activeSlots.computeIfAbsent(signatureId, k -> new ConcurrentHashMap<>())
                   .put(variantSlot, variant);
    }
}
