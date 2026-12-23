package io.casehub.agency.agentic.yaml.runtime;

import io.casehub.agency.agentic.yaml.topology.HiveTopologyCompiler;
import io.casehub.agency.agentic.yaml.compiler.CognitionCompiler;
import io.casehub.agency.agentic.yaml.compiler.PatternCompiler;
import io.casehub.agency.agentic.yaml.compiler.PromptOptimisationCompiler;
import io.casehub.agency.agentic.yaml.spec.TopologySpec;
import dev.langchain4j.model.chat.ChatModel;
import io.casehub.platform.api.expression.ExpressionEngine;
import io.quarkus.runtime.RuntimeValue;
import io.quarkus.runtime.annotations.Recorder;
import org.jspecify.annotations.Nullable;

@Recorder
public class AgenticRecorder {

    public PatternCompiler createCompiler(ExpressionEngine expressionEngine) {
        return new PatternCompiler(expressionEngine);
    }

    public CognitionCompiler createCognitionCompiler() {
        return new CognitionCompiler();
    }

    public PromptOptimisationCompiler createPromptOptimisationCompiler(
            @Nullable ChatModel chatModel) {
        var diversityRegistry = new io.casehub.agency.agentic.yaml.registry.DiversityStrategyRegistry();
        var optimiserRegistry = new io.casehub.agency.agentic.yaml.registry.PromptOptimiserRegistry(diversityRegistry);
        var scorerRegistry    = new io.casehub.agency.agentic.yaml.registry.ConfidenceScorerRegistry();
        return new PromptOptimisationCompiler(
                optimiserRegistry, scorerRegistry, chatModel);
    }


    public RuntimeValue<HiveTopologyCompiler.CompiledHive> compileHiveTopology(
            TopologySpec.Hive spec) {
        ChatModel chatModel = io.quarkus.arc.Arc.container().instance(ChatModel.class).get();
        return new RuntimeValue<>(new HiveTopologyCompiler().compile(spec, chatModel));
    }

    public RuntimeValue<io.casehub.agency.agentic.yaml.topology.DistributedTopologyCompiler.CompiledDistributed> compileDistributedTopology(
            TopologySpec.Distributed spec) {
        ChatModel chatModel = io.quarkus.arc.Arc.container().instance(ChatModel.class).get();
        return new RuntimeValue<>(new io.casehub.agency.agentic.yaml.topology.DistributedTopologyCompiler().compile(spec, chatModel));
    }


    public RuntimeValue<AgencySpecsBean> createSpecsBean(String preSerializedJson) {
        return new RuntimeValue<>(new AgencySpecsBean(preSerializedJson));
    }

}
