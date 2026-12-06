package io.casehub.agency.social.memory.evolution;

import io.casehub.api.model.improvement.ImprovementRequest;
import io.casehub.api.spi.improvement.ConflictStrategy;

import java.util.Map;
import java.util.UUID;

public class MemoryHygieneConflictStrategy implements ConflictStrategy {

    static final String SCOPE_KEY = "scopeId";

    @Override
    public String domainId() {
        return MemoryHygieneCategoryProvider.DOMAIN_ID;
    }

    @Override
    public ConflictResult check(ImprovementRequest request,
                                Map<UUID, ImprovementRequest> activeImprovements,
                                int trivialThreshold) {
        var scopeId = request.metadata().get(SCOPE_KEY);
        if (scopeId == null) {
            return new ConflictResult.Clear();
        }
        for (var entry : activeImprovements.entrySet()) {
            var activeScopeId = entry.getValue().metadata().get(SCOPE_KEY);
            if (scopeId.equals(activeScopeId)) {
                return new ConflictResult.Conflicting(entry.getKey(),
                                                      "Memory hygiene tuning already active for scope: " + scopeId);
            }
        }
        return new ConflictResult.Clear();
    }
}
