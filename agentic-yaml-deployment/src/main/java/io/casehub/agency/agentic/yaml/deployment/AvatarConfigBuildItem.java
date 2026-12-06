package io.casehub.agency.agentic.yaml.deployment;

import io.casehub.agency.agentic.yaml.spec.AvatarDefinition;
import io.quarkus.builder.item.SimpleBuildItem;
import org.jspecify.annotations.Nullable;

public final class AvatarConfigBuildItem extends SimpleBuildItem {

    private final @Nullable AvatarDefinition definition;

    public AvatarConfigBuildItem(@Nullable AvatarDefinition definition) {
        this.definition = definition;
    }

    public @Nullable AvatarDefinition definition() {
        return definition;
    }
}
