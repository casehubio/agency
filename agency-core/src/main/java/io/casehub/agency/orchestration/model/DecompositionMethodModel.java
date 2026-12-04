package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;
import java.time.Duration;
import java.util.List;

public record DecompositionMethodModel(
    String name,
    @Nullable String guard,
    @Nullable Double estimatedCost,
    @Nullable Duration estimatedDuration,
    List<TaskNodeModel> tasks
) {
    public DecompositionMethodModel {
        tasks = List.copyOf(tasks);
    }
}
