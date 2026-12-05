package io.casehub.agency.annotations.runtime;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.casehub.agency.orchestration.model.AgentResolver;
import io.casehub.agency.orchestration.model.PatternModelCompiler;
import io.quarkus.runtime.annotations.Recorder;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

@Recorder
public class AgencyAnnotationsRecorder {

    @SuppressWarnings({"unchecked", "rawtypes"})
    public Supplier<ExecutionModel<Object>> createExecutionModel(PatternDescriptor desc) {
        return () -> {
            var model    = PatternDescriptorMapper.map(desc);
            var compiler = new PatternModelCompiler(null);
            AgentResolver resolver = agent ->
                                             AgentRef.external(agent.name(), ctx ->
                                                                                     CompletableFuture.failedFuture(
                                                                                             new UnsupportedOperationException(
                                                                                                     "Invoke via CDI-resolved AgentProvider at runtime")));
            return (ExecutionModel) compiler.compile(model, resolver);
        };
    }
}
