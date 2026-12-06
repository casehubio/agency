package io.casehub.agency.annotations.runtime;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.casehub.agency.orchestration.execution.ModelCustomizer;
import io.casehub.agency.orchestration.model.AgentResolver;
import io.casehub.agency.orchestration.model.PatternModelCompiler;
import io.quarkus.runtime.RuntimeValue;
import io.quarkus.runtime.annotations.Recorder;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

@Recorder
public class AgencyAnnotationsRecorder {

    @SuppressWarnings({"unchecked", "rawtypes"})
    public RuntimeValue<ExecutionModel<Object>> createExecutionModel(PatternDescriptor desc) {
        var model    = PatternDescriptorMapper.map(desc);
        var compiler = new PatternModelCompiler(null);
        AgentResolver resolver = agent ->
                AgentRef.external(agent.name(), ctx ->
                        CompletableFuture.failedFuture(
                                new UnsupportedOperationException(
                                        "Invoke via CDI-resolved AgentProvider at runtime")));

        if (desc.customizers().isEmpty()) {
            return new RuntimeValue<>((ExecutionModel) compiler.compile(model, resolver));
        }

        List<ModelCustomizer<Object>> customizers = new ArrayList<>();
        for (var info : desc.customizers()) {
            customizers.add(buildCustomizer(info));
        }
        return new RuntimeValue<>((ExecutionModel) compiler.compile(model, resolver, customizers));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ModelCustomizer<Object> buildCustomizer(PatternDescriptor.CustomizerInfo info) {
        return executionModel -> {
            try {
                Class<?> declaringClass = Class.forName(info.declaringClass());
                Class<?>[] paramTypes = new Class<?>[1 + info.cdiParameterTypes().size()];
                paramTypes[0] = ExecutionModel.class;
                for (int i = 0; i < info.cdiParameterTypes().size(); i++) {
                    paramTypes[i + 1] = Class.forName(info.cdiParameterTypes().get(i));
                }
                var method = declaringClass.getDeclaredMethod(info.methodName(), paramTypes);
                method.setAccessible(true);

                Object[] args = new Object[paramTypes.length];
                args[0] = executionModel;
                for (int i = 0; i < info.cdiParameterTypes().size(); i++) {
                    args[i + 1] = io.quarkus.arc.Arc.container()
                            .instance(paramTypes[i + 1]).get();
                }
                return (ExecutionModel<Object>) method.invoke(null, args);
            } catch (Exception e) {
                throw new RuntimeException(
                        "Failed to invoke @Customize method " + info.declaringClass()
                                + "." + info.methodName(), e);
            }
        };
    }
}
