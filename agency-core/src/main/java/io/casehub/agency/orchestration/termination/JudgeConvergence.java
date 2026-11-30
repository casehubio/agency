package io.casehub.agency.orchestration.termination;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.execution.AgentInvoker;

import java.util.List;
import java.util.function.Predicate;

public class JudgeConvergence<T> implements TerminationCondition<T> {

    private static final System.Logger LOG = System.getLogger(JudgeConvergence.class.getName());

    private final AgentRef                        judge;
    private final AgentInvoker<List<AgentResult>> invoker;
    private final int                             maxIterations;
    private final Predicate<AgentResult>          convergencePredicate;
    private final int                             agentCount;

    public JudgeConvergence(AgentRef judge,
                            AgentInvoker<List<AgentResult>> invoker,
                            int maxIterations,
                            Predicate<AgentResult> convergencePredicate,
                            int agentCount) {
        this.judge                = judge;
        this.invoker              = invoker;
        this.maxIterations        = maxIterations;
        this.convergencePredicate = convergencePredicate;
        this.agentCount           = agentCount;
    }

    public JudgeConvergence(AgentRef judge,
                            AgentInvoker<List<AgentResult>> invoker,
                            int maxIterations,
                            Predicate<AgentResult> convergencePredicate) {
        this(judge, invoker, maxIterations, convergencePredicate, 1);
    }

    public JudgeConvergence(AgentRef judge, int maxIterations) {
        if (!(judge instanceof AgentRef.ExternalAgent)) {
            throw new IllegalArgumentException(
                    "Convenience constructor requires ExternalAgent, got: "
                    + judge.getClass().getSimpleName());
        }
        this.judge                = judge;
        this.invoker              = AgentInvoker.defaultInvoker();
        this.maxIterations        = maxIterations;
        this.convergencePredicate = result ->
                                            result.status() == AgentResult.AgentResultStatus.SUCCESS;
        this.agentCount           = 1;
    }

    @Override
    public TerminationDecision evaluate(TerminationContext<T> context) {
        if (context.iterationCount() >= maxIterations) {
            return new TerminationDecision.Complete("Max iterations reached (" + maxIterations + ")");
        }
        if (agentCount > 1 && context.results().size() % agentCount != 0) {
            return TerminationDecision.Continue.INSTANCE;
        }
        try {
            var judgeResult = invoker.invoke(judge, context.results())
                                     .await().indefinitely();
            if (convergencePredicate.test(judgeResult)) {
                return new TerminationDecision.Complete(judgeResult.output());
            }
            return TerminationDecision.Continue.INSTANCE;
        } catch (Exception e) {
            LOG.log(System.Logger.Level.WARNING, "Judge invocation failed, continuing", e);
            return TerminationDecision.Continue.INSTANCE;
        }
    }
}
