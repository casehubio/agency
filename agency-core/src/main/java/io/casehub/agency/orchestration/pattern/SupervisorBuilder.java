package io.casehub.agency.orchestration.pattern;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.routing.FirstMatchRouting;
import io.casehub.agency.orchestration.routing.LlmSelectedRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.casehub.platform.agent.AgentProvider;

import java.util.function.Function;

public class SupervisorBuilder<T> extends AbstractPatternBuilder<T, SupervisorBuilder<T>> {

    private AgentProvider agentProvider;
    private Function<T, String> stateRenderer;

    public SupervisorBuilder() {
        this.task = "supervisor";
        this.patternType = io.casehub.agency.orchestration.execution.PatternType.SUPERVISOR;
        this.routing = new FirstMatchRouting<>(c -> true);
        this.decomposition = new IdentityDecomposition<>();
        this.activation = new OnExplicitDispatch<>();
        this.aggregation = new PassThrough<>();
        this.termination = ctx -> {
            if (ctx.iterationCount() >= 10) {
                var agg = ctx.aggregationResult();
                if (agg.isPresent() && agg.get() instanceof io.casehub.agency.orchestration.aggregation.AggregationResult.Resolved resolved) {
                    return new io.casehub.agency.orchestration.termination.TerminationDecision.Complete(resolved.value());
                }
                return new io.casehub.agency.orchestration.termination.TerminationDecision.Complete("Max iterations reached (10)");
            }
            return io.casehub.agency.orchestration.termination.TerminationDecision.Continue.INSTANCE;
        };
    }

    public SupervisorBuilder(AgentProvider agentProvider) {
        this();
        this.agentProvider = agentProvider;
        this.routing = new LlmSelectedRouting<>(agentProvider);
    }

    /**
     * Sets a state renderer that converts typed state {@code T} to a String
     * representation for the LLM routing prompt. Eagerly applies — if an
     * {@link AgentProvider} is available, immediately replaces the routing
     * strategy with a new {@link LlmSelectedRouting} using this renderer.
     *
     * <p>Last-writer-wins with {@link #route}: calling {@code stateRenderer()}
     * after {@code route()} replaces the custom routing with LLM routing;
     * calling {@code route()} after {@code stateRenderer()} replaces LLM
     * routing with the custom strategy.
     */
    public SupervisorBuilder<T> stateRenderer(Function<T, String> stateRenderer) {
        this.stateRenderer = stateRenderer;
        if (agentProvider != null) {
            this.routing = new LlmSelectedRouting<>(agentProvider, stateRenderer);
        }
        return this;
    }

    @Override
    public SupervisorBuilder<T> agents(AgentRef... agents) {
        return (SupervisorBuilder<T>) super.agents(agents);
    }

    @Override
    public SupervisorBuilder<T> agents(RoutingCandidate... candidates) {
        return (SupervisorBuilder<T>) super.agents(candidates);
    }
}
