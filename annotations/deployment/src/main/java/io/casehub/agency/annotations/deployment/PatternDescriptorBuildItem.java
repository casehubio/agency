package io.casehub.agency.annotations.deployment;

import io.casehub.agency.annotations.runtime.PatternDescriptor;
import io.quarkus.builder.item.SimpleBuildItem;

import java.util.List;

public final class PatternDescriptorBuildItem extends SimpleBuildItem {

    private final List<PatternDescriptor> descriptors;

    public PatternDescriptorBuildItem(List<PatternDescriptor> descriptors) {
        this.descriptors = List.copyOf(descriptors);
    }

    public List<PatternDescriptor> descriptors() {
        return descriptors;
    }
}
