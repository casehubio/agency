package io.casehub.agency.core.yaml.runtime;

import io.casehub.agency.agentic.yaml.topology.HiveTopologyCompiler;
import io.casehub.agency.core.yaml.compiler.CognitionCompiler;
import io.casehub.agency.core.yaml.compiler.PatternCompiler;
import io.casehub.agency.core.yaml.compiler.PromptOptimisationCompiler;
import io.casehub.agency.core.yaml.spec.TopologySpec;
import io.casehub.platform.agent.AgentProvider;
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
            @Nullable AgentProvider agentProvider) {
        var diversityRegistry = new io.casehub.agency.core.yaml.registry.DiversityStrategyRegistry();
        var optimiserRegistry = new io.casehub.agency.core.yaml.registry.PromptOptimiserRegistry(diversityRegistry);
        var scorerRegistry    = new io.casehub.agency.core.yaml.registry.ConfidenceScorerRegistry();
        return new PromptOptimisationCompiler(
                optimiserRegistry, scorerRegistry, agentProvider);
    }


    public RuntimeValue<HiveTopologyCompiler.CompiledHive> compileHiveTopology(
            TopologySpec.Hive spec, io.quarkus.arc.runtime.BeanContainer beanContainer) {
        AgentProvider agentProvider = beanContainer.beanInstance(AgentProvider.class);
        return new RuntimeValue<>(new HiveTopologyCompiler().compile(spec, agentProvider));
    }

    public RuntimeValue<io.casehub.agency.agentic.yaml.topology.DistributedTopologyCompiler.CompiledDistributed> compileDistributedTopology(
            TopologySpec.Distributed spec, io.quarkus.arc.runtime.BeanContainer beanContainer) {
        AgentProvider agentProvider = beanContainer.beanInstance(AgentProvider.class);
        return new RuntimeValue<>(new io.casehub.agency.agentic.yaml.topology.DistributedTopologyCompiler().compile(spec, agentProvider));
    }


    public RuntimeValue<AgencySpecsBean> createSpecsBean(String preSerializedJson) {
        return new RuntimeValue<>(new AgencySpecsBean(preSerializedJson));
    }

}
