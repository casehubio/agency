package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;
import java.util.List;

public record OversightModel(
    String classifier,
    boolean reversible,
    @Nullable List<String> candidateGroups
) {}
