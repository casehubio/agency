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

import java.util.ArrayList;
import java.util.List;

import static io.quarkus.deployment.annotations.ExecutionTime.STATIC_INIT;

class AgencyAnnotationsProcessor {

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem("casehub-agency-annotations");
    }

    @BuildStep
    PatternDescriptorBuildItem scanPatternAnnotations(CombinedIndexBuildItem combinedIndex) {
        var step = new PatternAnnotationStep();
        var descriptors = step.scan(combinedIndex.getIndex());
        return new PatternDescriptorBuildItem(descriptors);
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
