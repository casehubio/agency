package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;
import java.util.List;

public sealed interface TaskNodeModel {
    String name();

    record Primitive(String name, @Nullable String description,
                     @Nullable AgentModel executor) implements TaskNodeModel {}

    record Compound(String name, @Nullable String description,
                    List<TaskNodeModel> subtasks) implements TaskNodeModel {
        public Compound {
            subtasks = List.copyOf(subtasks);
        }
    }
}
