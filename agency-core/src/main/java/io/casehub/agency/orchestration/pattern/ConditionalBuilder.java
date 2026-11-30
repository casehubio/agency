package io.casehub.agency.orchestration.pattern;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.termination.TerminationDecision;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

public class ConditionalBuilder<T> extends AbstractPatternBuilder<T, ConditionalBuilder<T>> {

    private final List<Branch<T>> branches = new ArrayList<>();
    private       AgentRef        defaultAgent;

    public ConditionalBuilder() {
        this.task          = "conditional";
        this.patternType   = io.casehub.agency.orchestration.execution.PatternType.CONDITIONAL;
        this.decomposition = new IdentityDecomposition<>();
        this.activation    = new OnExplicitDispatch<>();
        this.aggregation   = new PassThrough<>();
        this.termination   = ctx -> ctx.iterationCount() >= 1
                                    ? new TerminationDecision.Complete(ctx.results())
                                    : TerminationDecision.Continue.INSTANCE;
    }

    public ConditionalBuilder<T> when(Predicate<T> predicate, AgentRef agent) {
        branches.add(new Branch<>(predicate, agent));
        return this;
    }

    public ConditionalBuilder<T> otherwise(AgentRef agent) {
        this.defaultAgent = agent;
        return this;
    }

    @Override
    public ExecutionModel<T> build() {
        var allCandidates = new ArrayList<RoutingCandidate>();
        for (var branch : branches) {
            allCandidates.add(new RoutingCandidate(branch.agent, null));
        }
        if (defaultAgent != null) {
            allCandidates.add(new RoutingCandidate(defaultAgent, null));
        }
        this.candidateSupplier = () -> allCandidates;

        this.routing = ctx -> {
            for (var branch : branches) {
                if (branch.predicate.test(ctx.state())) {
                    return new RoutingDecision.Selected(List.of(branch.agent));
                }
            }
            if (defaultAgent != null) {
                return new RoutingDecision.Selected(List.of(defaultAgent));
            }
            return new RoutingDecision.Unresolvable("No branch matched state");
        };
        return super.build();
    }

    private record Branch<T>(Predicate<T> predicate, AgentRef agent) {}
}
