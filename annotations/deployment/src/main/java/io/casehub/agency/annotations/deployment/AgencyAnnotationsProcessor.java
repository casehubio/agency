package io.casehub.agency.annotations.deployment;

import io.casehub.agency.annotations.runtime.AgencyAnnotationsRecorder;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.annotations.Record;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.runtime.RuntimeValue;
import jakarta.inject.Singleton;

import io.casehub.agency.annotations.runtime.PatternDescriptor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static io.quarkus.deployment.annotations.ExecutionTime.STATIC_INIT;

class AgencyAnnotationsProcessor {

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem("casehub-agency-annotations");
    }

    @BuildStep
    PatternDescriptorBuildItem scanPatternAnnotations(CombinedIndexBuildItem combinedIndex) {
        var patternStep = new PatternAnnotationStep();
        var descriptors = patternStep.scan(combinedIndex.getIndex());

        var customizeStep = new CustomizeAnnotationStep();
        var customizers = customizeStep.scan(combinedIndex.getIndex());

        var enriched = mergeCustomizers(descriptors, customizers);
        return new PatternDescriptorBuildItem(enriched);
    }

    private List<PatternDescriptor> mergeCustomizers(
            List<PatternDescriptor> descriptors,
            List<CustomizeAnnotationStep.CustomizeInfo> customizers) {
        if (customizers.isEmpty()) {
            return descriptors;
        }
        var byClass = new HashMap<String, List<PatternDescriptor.CustomizerInfo>>();
        for (var c : customizers) {
            byClass.computeIfAbsent(c.declaringClass(), k -> new ArrayList<>())
                    .add(new PatternDescriptor.CustomizerInfo(
                            c.declaringClass(), c.methodName(), c.cdiParameterTypes()));
        }
        return descriptors.stream()
                .map(d -> {
                    var match = byClass.getOrDefault(d.declaringClassName(), List.of());
                    if (match.isEmpty()) {
                        return d;
                    }
                    return new PatternDescriptor(d.patternType(), d.attributes(),
                            d.participants(), d.beanName(), d.governance(),
                            d.declaringClassName(), match);
                })
                .toList();
    }

    @BuildStep
    void validateGovernanceAnnotations(CombinedIndexBuildItem combinedIndex) {
        var step = new GovernanceAnnotationStep();
        step.scan(combinedIndex.getIndex());
    }

    @BuildStep
    @Record(STATIC_INIT)
    List<SyntheticBeanBuildItem> compilePatterns(
            AgencyAnnotationsRecorder recorder,
            PatternDescriptorBuildItem patterns) {
        var result = new ArrayList<SyntheticBeanBuildItem>();
        for (var desc : patterns.descriptors()) {
            RuntimeValue<ExecutionModel<Object>> rv = recorder.createExecutionModel(desc);
            result.add(SyntheticBeanBuildItem.configure(ExecutionModel.class)
                    .scope(Singleton.class)
                    .runtimeValue(rv)
                    .named(desc.beanName())
                    .done());
        }
        return result;
    }
}
