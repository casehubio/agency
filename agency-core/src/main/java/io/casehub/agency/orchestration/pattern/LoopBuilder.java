package io.casehub.agency.orchestration.pattern;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.casehub.agency.orchestration.routing.RoundRobinRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.casehub.agency.orchestration.termination.TerminationDecision;

import java.util.function.Predicate;

public class LoopBuilder<T> extends AbstractPatternBuilder<T, LoopBuilder<T>> {

    private int          maxIterations = 10;
    private Predicate<T> exitPredicate;

    public LoopBuilder() {
        this.task          = "loop";
        this.patternType   = io.casehub.agency.orchestration.execution.PatternType.LOOP;
        this.routing       = new RoundRobinRouting<>();
        this.decomposition = new IdentityDecomposition<>();
        this.activation    = new OnExplicitDispatch<>();
        this.aggregation   = new PassThrough<>();
        this.termination   = new MaxIterationsTermination<>(maxIterations);
    }

    public LoopBuilder<T> maxIterations(int max) {
        this.maxIterations = max;
        return this;
    }

    public LoopBuilder<T> exitCondition(Predicate<T> predicate) {
        this.exitPredicate = predicate;
        return this;
    }

    @Override
    public ExecutionModel<T> build() {
        if (exitPredicate != null) {
            int maxIter = this.maxIterations;
            this.termination = ctx -> {
                if (exitPredicate.test(ctx.state())) {
                    return new TerminationDecision.Complete(ctx.state());
                }
                if (ctx.iterationCount() >= maxIter) {
                    return new TerminationDecision.Complete("Max iterations");
                }
                return TerminationDecision.Continue.INSTANCE;
            };
        } else {
            this.termination = new MaxIterationsTermination<>(maxIterations);
        }
        return super.build();
    }

    @Override
    public LoopBuilder<T> agents(AgentRef... agents) {
        return (LoopBuilder<T>) super.agents(agents);
    }
}
