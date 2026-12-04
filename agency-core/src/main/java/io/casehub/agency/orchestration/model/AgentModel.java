package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;
import java.util.List;

public sealed interface AgentModel {
    String name();
    @Nullable String description();
    @Nullable List<String> capabilities();
    @Nullable String model();

    record Worker(String name, @Nullable String description,
                  @Nullable List<String> capabilities,
                  @Nullable String model) implements AgentModel {}

    record Channel(String name, @Nullable String description,
                   @Nullable List<String> capabilities,
                   @Nullable String model,
                   String channelId) implements AgentModel {}

    record Human(String name, @Nullable String description,
                 @Nullable List<String> capabilities,
                 @Nullable String model) implements AgentModel {}

    record External(String name, @Nullable String description,
                    @Nullable List<String> capabilities,
                    @Nullable String model) implements AgentModel {}

    record Composed(String name, @Nullable String description,
                    @Nullable List<String> capabilities,
                    @Nullable String model,
                    PatternModel pattern) implements AgentModel {}

    static Worker worker(String name) {
        return new Worker(name, null, null, null);
    }
}
