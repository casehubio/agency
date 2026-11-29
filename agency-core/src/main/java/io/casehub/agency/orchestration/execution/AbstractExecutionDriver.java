package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.ActivationContext;
import io.casehub.agency.orchestration.aggregation.AggregationContext;
import io.casehub.agency.orchestration.aggregation.AggregationResult;
import io.casehub.agency.deliberation.judgment.JudgmentContext;
import io.casehub.agency.deliberation.judgment.JudgmentDecision;
import io.casehub.agency.orchestration.routing.RoutingContext;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.termination.TerminationContext;
import io.casehub.agency.orchestration.termination.TerminationDecision;
import io.smallrye.mutiny.Uni;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Abstract base for execution drivers that composes the five agentic SPIs.
 * Extracts the common five-phase loop: route -> activate -> dispatch -> aggregate -> terminate.
 *
 * <p>Tracks per-agent activation state across iterations and populates {@link ActivationContext}
 * with tracked data instead of hardcoded zeros. Calls {@code onExecutionStart} and
 * {@code onExecutionComplete} lifecycle hooks.
 *
 * <p>Subclasses implement {@link #runLoop(ExecutionModel, Object)} to control iteration
 * vs. event-wait semantics.
 */
public abstract class AbstractExecutionDriver<T> implements ExecutionDriver<T> {

    private static final System.Logger LOG = System.getLogger(AbstractExecutionDriver.class.getName());

    protected final AgentInvoker<T> invoker;
    protected final AtomicReference<ExecutionState> currentState = new AtomicReference<>(new ExecutionState.Idle());
    protected volatile boolean cancelled = false;

    // Per-agent tracked state
    protected final Map<AgentRef, Integer> activationCounts = new HashMap<>();
    protected final Map<AgentRef, Integer> consecutiveIdleCounts = new HashMap<>();
    protected AggregationResult lastAggregationResult = null;
    protected String lastJudgmentFeedback = null;
    protected Instant executionStart;
    protected int iterationCount;

    protected AbstractExecutionDriver() {
        this(AgentInvoker.defaultInvoker());
    }

    protected AbstractExecutionDriver(AgentInvoker<T> invoker) {
        this.invoker = invoker;
    }

    @Override
    public final Uni<ExecutionResult> execute(ExecutionModel<T> model, T initialContext) {
        return Uni.createFrom().item(() -> {
            cancelled = false;
            activationCounts.clear();
            consecutiveIdleCounts.clear();
            lastAggregationResult = null;
            lastJudgmentFeedback = null;
            executionStart = Instant.now();
            iterationCount = 0;

            notifyExecutionStart(model);

            ExecutionResult result = null;
            try {
                result = runLoop(model, initialContext);
            } catch (Exception e) {
                LOG.log(System.Logger.Level.ERROR, "Execution failed", e);
                result = new ExecutionResult.Failed(e.getMessage(), e);
                throw e;
            } finally {
                if (result != null) {
                    notifyExecutionComplete(model, result);
                }
            }
            return result;
        });
    }

    /**
     * Subclass-specific loop structure. OrchestratedDriver uses a while loop;
     * ChoreographedDriver transitions to WaitingForEvent between iterations.
     */
    protected abstract ExecutionResult runLoop(ExecutionModel<T> model, T context);

    /**
     * Executes one iteration of the five-phase loop. Returns null for Continue,
     * otherwise returns the terminal ExecutionResult.
     */
    protected ExecutionResult executeIteration(ExecutionModel<T> model, T context,
                                                int iteration, Instant start,
                                                List<AgentResult> allResults) {
        iterationCount++;
        // Phase 1: refresh candidates and route
        var candidates = model.candidateSupplier().get();
        var routingCtx = new RoutingContext<>(model.task(), candidates, context);
        var decision = model.routing().route(routingCtx);

        notifyRoutingDecision(model, decision, candidates);

        // Phase 2: handle routing outcome
        if (decision instanceof RoutingDecision.Selected selected) {
            var results = dispatchAgents(model, selected.agents(), context);
            allResults.addAll(results);

            var aggCtx = new AggregationContext<>(context);
            var aggregated = model.aggregation().aggregate(results, aggCtx);

            lastAggregationResult = aggregated;
            notifyAggregation(model, aggregated);
        } else if (decision instanceof RoutingDecision.SwarmAssignment assignment) {
            var results = dispatchAgents(model, assignment.agents(), context);
            allResults.addAll(results);

            var aggCtx = new AggregationContext<>(context);
            var aggregated = model.aggregation().aggregate(results, aggCtx);

            lastAggregationResult = aggregated;
            notifyAggregation(model, aggregated);
        } else if (decision instanceof RoutingDecision.Unresolvable unresolvable) {
            var action = model.failurePolicy().onRoutingFailure();
            if (action == FailurePolicy.RoutingFailureAction.FAIL) {
                transition(model, new ExecutionState.Faulted());
                return new ExecutionResult.Failed(unresolvable.reason(), null);
            } else if (action == FailurePolicy.RoutingFailureAction.ESCALATE) {
                return new ExecutionResult.Escalated(unresolvable.reason());
            }
            // RETRY_BROADER: fall through to continue the loop
        } else if (decision instanceof RoutingDecision.Escalate escalate) {
            return new ExecutionResult.Escalated(escalate.reason());
        }

        // Phase 3.5: Judgment (if configured)
        if (model.judgment() != null) {
            var judgmentCtx = new JudgmentContext<>(
                context, allResults, lastAggregationResult, iteration, lastJudgmentFeedback);
            var judgmentDecision = model.judgment().evaluate(judgmentCtx);
            notifyJudgment(model, judgmentDecision);

            if (judgmentDecision instanceof JudgmentDecision.Rejected rejected) {
                lastJudgmentFeedback = rejected.feedback();
                return afterRejection(model, context, iteration, start, allResults, rejected);
            } else if (judgmentDecision instanceof JudgmentDecision.Escalated escalated) {
                return new ExecutionResult.Escalated(escalated.reason());
            } else {
                lastJudgmentFeedback = null;
            }
        }

        // Phase 4: evaluate termination
        var elapsed = Duration.between(start, Instant.now());
        var termCtx = new TerminationContext<>(
                context, iteration + 1, elapsed, List.copyOf(allResults));
        var termDecision = model.termination().evaluate(termCtx);

        notifyTermination(model, termDecision);

        if (termDecision instanceof TerminationDecision.Complete complete) {
            transition(model, new ExecutionState.Complete());
            return new ExecutionResult.Completed(complete.result());
        } else if (termDecision instanceof TerminationDecision.Failed failed) {
            transition(model, new ExecutionState.Faulted());
            return new ExecutionResult.Failed(failed.reason(), null);
        } else if (termDecision instanceof TerminationDecision.Escalate escalate) {
            return new ExecutionResult.Escalated(escalate.reason());
        }
        // TerminationDecision.Continue: loop continues
        return null;
    }

    /**
     * A rejected iteration is retried, but only while the termination condition allows another
     * iteration; otherwise a judge that keeps rejecting would loop forever. Rejected work is
     * never reported as completed: when termination says stop, the run fails with the feedback.
     */
    private ExecutionResult afterRejection(ExecutionModel<T> model, T context, int iteration,
                                           Instant start, List<AgentResult> allResults,
                                           JudgmentDecision.Rejected rejected) {
        var termCtx = new TerminationContext<>(
                context, iteration + 1, Duration.between(start, Instant.now()),
                List.copyOf(allResults));
        var termDecision = model.termination().evaluate(termCtx);
        // Notified for every decision, as on the non-rejected path: listeners count
        // iterations from the Continue notifications.
        notifyTermination(model, termDecision);
        if (termDecision instanceof TerminationDecision.Continue) {
            return null;
        }
        if (termDecision instanceof TerminationDecision.Escalate escalate) {
            return new ExecutionResult.Escalated(escalate.reason());
        }
        transition(model, new ExecutionState.Faulted());
        return new ExecutionResult.Failed(
                "Judgment rejected the result and no further iteration is allowed: "
                        + rejected.feedback(), null);
    }

    protected List<AgentResult> dispatchAgents(ExecutionModel<T> model,
                                                List<AgentRef> agents,
                                                T context) {
        var results = new ArrayList<AgentResult>();
        for (var agent : agents) {
            notifyAgentDispatched(model, agent);

            var activationCount = activationCounts.getOrDefault(agent, 0);
            var consecutiveIdleCount = consecutiveIdleCounts.getOrDefault(agent, 0);
            var activationCtx = new ActivationContext<>(
                    null, context, agent, activationCount,
                    Optional.ofNullable(lastAggregationResult), consecutiveIdleCount);

            var activated = model.activation().shouldActivate(activationCtx);

            notifyActivation(model, agent, activated);

            if (!activated) {
                consecutiveIdleCounts.put(agent, consecutiveIdleCount + 1);
                continue;
            }

            consecutiveIdleCounts.put(agent, 0);
            activationCounts.put(agent, activationCount + 1);

            var result = invokeAgent(model, agent, context);
            results.add(result);

            notifyAgentResult(model, result);
        }
        return results;
    }

    protected AgentResult invokeAgent(ExecutionModel<T> model, AgentRef agent, T context) {
        transition(model, new ExecutionState.WaitingForAgent(agent));
        var start = Instant.now();
        try {
            var result = invoker.invoke(agent, context).await().indefinitely();
            var elapsed = Duration.between(start, Instant.now());
            return new AgentResult(result.agent(), result.output(), elapsed, result.status());
        } catch (Exception e) {
            var elapsed = Duration.between(start, Instant.now());
            LOG.log(System.Logger.Level.WARNING, "Agent invocation failed", e);
            notifyFailure(model, agent, e);
            return new AgentResult(agent, e.getMessage(), elapsed, AgentResult.AgentResultStatus.FAILURE);
        }
    }

    protected void transition(ExecutionModel<T> model, ExecutionState newState) {
        var old = currentState.getAndSet(newState);
        for (var listener : model.listeners()) {
            listener.onStateTransition(old, newState);
        }
    }

    protected void notifyExecutionStart(ExecutionModel<T> model) {
        for (var listener : model.listeners()) {
            listener.onExecutionStart(model);
        }
    }

    protected void notifyExecutionComplete(ExecutionModel<T> model, ExecutionResult result) {
        var elapsed = Duration.between(executionStart, Instant.now());
        for (var listener : model.listeners()) {
            listener.onExecutionComplete(result, elapsed, iterationCount);
        }
    }

    protected void notifyRoutingDecision(ExecutionModel<T> model,
                                          RoutingDecision decision,
                                          List<RoutingCandidate> candidates) {
        for (var listener : model.listeners()) {
            listener.onRoutingDecision(decision, candidates);
        }
    }

    protected void notifyAggregation(ExecutionModel<T> model, AggregationResult result) {
        for (var listener : model.listeners()) {
            listener.onAggregation(result);
        }
    }

    protected void notifyTermination(ExecutionModel<T> model, TerminationDecision decision) {
        for (var listener : model.listeners()) {
            listener.onTermination(decision);
        }
    }

    protected void notifyAgentDispatched(ExecutionModel<T> model, AgentRef agent) {
        for (var listener : model.listeners()) {
            listener.onAgentDispatched(agent);
        }
    }

    protected void notifyActivation(ExecutionModel<T> model, AgentRef agent, boolean activated) {
        for (var listener : model.listeners()) {
            listener.onActivation(agent, activated);
        }
    }

    protected void notifyAgentResult(ExecutionModel<T> model, AgentResult result) {
        for (var listener : model.listeners()) {
            listener.onAgentResult(result);
        }
    }

    protected void notifyJudgment(ExecutionModel<T> model, JudgmentDecision decision) {
        for (var listener : model.listeners()) {
            listener.onJudgment(decision);
        }
    }

    protected void notifyFailure(ExecutionModel<T> model, AgentRef agent, Throwable cause) {
        for (var listener : model.listeners()) {
            listener.onFailure(agent, cause);
        }
    }

    protected boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    @Override
    public ExecutionState state() {
        return currentState.get();
    }
}
