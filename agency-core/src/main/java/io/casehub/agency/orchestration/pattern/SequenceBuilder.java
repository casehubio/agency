package io.casehub.agency.orchestration.pattern;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.routing.SequentialRouting;
import io.casehub.agency.orchestration.termination.TerminationDecision;

public class SequenceBuilder<T> extends AbstractPatternBuilder<T, SequenceBuilder<T>> {

    private int agentCount = 0;

    public SequenceBuilder() {
        this.task = "sequence";
        this.patternType = io.casehub.agency.orchestration.execution.PatternType.SEQUENCE;
        this.decomposition = new IdentityDecomposition<>();
        this.activation = new OnExplicitDispatch<>();
        this.aggregation = new PassThrough<>();
    }

    @Override
    public SequenceBuilder<T> agents(AgentRef... agents) {
        this.agentCount = agents.length;
        int count = this.agentCount;
        this.routing = new SequentialRouting<>();
        this.termination = sequenceTermination(count);
        return (SequenceBuilder<T>) super.agents(agents);
    }

    @Override
    public SequenceBuilder<T> agents(RoutingCandidate... candidates) {
        this.agentCount = candidates.length;
        int count = this.agentCount;
        this.routing = new SequentialRouting<>();
        this.termination = sequenceTermination(count);
        return (SequenceBuilder<T>) super.agents(candidates);
    }

    private static <T> io.casehub.agency.orchestration.termination.TerminationCondition<T> sequenceTermination(int count) {
        return ctx -> {
            if (!ctx.results().isEmpty()) {
                var lastResult = ctx.results().get(ctx.results().size() - 1);
                if (lastResult.status() == AgentResult.AgentResultStatus.FAILURE) {
                    return new TerminationDecision.Failed("Sequence step failed: " + lastResult.output());
                }
            }
            if (ctx.iterationCount() >= count) {
                return new TerminationDecision.Complete(ctx.results().isEmpty() ? null :
                                                        ctx.results().get(ctx.results().size() - 1).output());
            }
            return TerminationDecision.Continue.INSTANCE;
        };
    }
}
