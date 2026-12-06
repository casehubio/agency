package io.casehub.agency.annotations.deployment;

import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

class CustomizeAnnotationStep {

    static final DotName CUSTOMIZE = DotName.createSimple("io.casehub.engine.annotations.Customize");

    static final DotName EXECUTION_MODEL =
            DotName.createSimple("io.casehub.agency.orchestration.execution.ExecutionModel");

    static final Set<DotName> PATTERN_ANNOTATIONS = Set.of(
            PatternAnnotationStep.SUPERVISOR, PatternAnnotationStep.SEQUENCE,
            PatternAnnotationStep.PARALLEL, PatternAnnotationStep.LOOP,
            PatternAnnotationStep.CONDITIONAL, PatternAnnotationStep.DEBATE,
            PatternAnnotationStep.VOTING, PatternAnnotationStep.HTN
    );

    static final Set<String> NON_CDI_PACKAGES = Set.of(
            "java.lang", "java.util", "java.io", "java.math", "java.time"
    );

    record CustomizeInfo(
            String declaringClass,
            String methodName,
            List<String> cdiParameterTypes
    ) {}

    void validate(IndexView index) {
        scan(index);
    }

    List<CustomizeInfo> scan(IndexView index) {
        List<CustomizeInfo> results = new ArrayList<>();

        for (AnnotationInstance ann : index.getAnnotations(CUSTOMIZE)) {
            if (ann.target().kind() != AnnotationTarget.Kind.METHOD) {
                continue;
            }
            MethodInfo method = ann.target().asMethod();

            if (method.parametersCount() == 0) {
                continue;
            }

            Type firstParamType = method.parameterType(0);
            String firstParamName = firstParamType.name().toString();

            if (!EXECUTION_MODEL.toString().equals(firstParamName)) {
                continue;
            }

            validatePatternPresent(method);
            validateReturnType(method);
            List<String> cdiParams = validateAndExtractCdiParams(method);

            results.add(new CustomizeInfo(
                    method.declaringClass().name().toString(),
                    method.name(),
                    cdiParams
            ));
        }

        return results;
    }

    private void validatePatternPresent(MethodInfo method) {
        ClassInfo declaringClass = method.declaringClass();
        boolean hasPattern = false;
        for (MethodInfo m : declaringClass.methods()) {
            for (DotName pattern : PATTERN_ANNOTATIONS) {
                if (m.hasAnnotation(pattern)) {
                    hasPattern = true;
                    break;
                }
            }
            if (hasPattern) break;
        }
        if (!hasPattern) {
            throw new IllegalStateException(
                    "@Customize method " + declaringClass.name() + "." + method.name()
                            + " but the declaring class has no pattern annotation");
        }
    }

    private void validateReturnType(MethodInfo method) {
        Type returnType = method.returnType();
        if (!EXECUTION_MODEL.equals(returnType.name())) {
            throw new IllegalStateException(
                    "@Customize method " + method.declaringClass().name() + "." + method.name()
                            + " must return ExecutionModel<?>");
        }
    }

    private List<String> validateAndExtractCdiParams(MethodInfo method) {
        List<String> cdiParams = new ArrayList<>();

        for (int i = 1; i < method.parametersCount(); i++) {
            Type paramType = method.parameterType(i);
            String typeName = paramType.name().toString();

            if (isNonCdiType(typeName)) {
                throw new IllegalStateException(
                        "@Customize parameter '" + typeName + "' of method "
                                + method.declaringClass().name() + "." + method.name()
                                + " is not a CDI bean — use a CDI-managed type");
            }

            cdiParams.add(typeName);
        }

        return cdiParams;
    }

    private boolean isNonCdiType(String typeName) {
        for (String pkg : NON_CDI_PACKAGES) {
            if (typeName.startsWith(pkg + ".")) {
                return true;
            }
        }
        return typeName.indexOf('.') == -1;
    }
}
