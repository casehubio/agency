package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.deliberation.judgment.JudgmentContext;
import io.casehub.agency.deliberation.judgment.JudgmentDecision;
import io.casehub.agency.orchestration.activation.ActivationContext;
import io.casehub.agency.orchestration.aggregation.AggregationContext;
import io.casehub.agency.orchestration.aggregation.AggregationResult;
import io.casehub.agency.orchestration.routing.RoutingContext;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.agency.orchestration.termination.TerminationContext;
import io.casehub.agency.orchestration.termination.TerminationDecision;
import io.smallrye.mutiny.Uni;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public abstract class AbstractExecutionDriver<T> implements ExecutionDriver<T> {

    private static final System.Logger LOG = System.getLogger(AbstractExecutionDriver.class.getName());

    protected final AgentInvoker<T> invoker;
    private volatile RunContext activeRun;


    protected AbstractExecutionDriver() {
        this(AgentInvoker.defaultInvoker());
    }

    protected AbstractExecutionDriver(AgentInvoker<T> invoker) {
        this.invoker = invoker;
    }

    @Override
    public final Uni<ExecutionResult> execute(ExecutionModel<T> model, T initialContext) {
        return Uni.createFrom().item(() -> {
            var run = createRunContext();
            onRunStarted(run);

            notifyExecutionStart(model, run);

            ExecutionResult result = null;
            try {
                result = runLoop(model, initialContext, run);
            } catch (Exception e) {
                LOG.log(System.Logger.Level.ERROR, "Execution failed", e);
                result = new ExecutionResult.Failed(e.getMessage(), e);
                throw e;
            } finally {
                if (result != null) {
                    notifyExecutionComplete(model, result, run);
                }
                onRunFinished();
            }
            return result;
        });
    }

    RunContext createRunContext() {
        return new RunContext();
    }

    void onRunStarted(RunContext run) {
        this.activeRun = run;
    }

    void onRunFinished() {
        // activeRun is NOT cleared — state() must return the terminal state after execution.
        // A new execute() call replaces it via onRunStarted().
    }

    RunContext getActiveRun() {
        return activeRun;
    }


    protected abstract ExecutionResult runLoop(ExecutionModel<T> model, T context, RunContext run);

    protected ExecutionResult executeIteration(ExecutionModel<T> model, T context,
                                               int iteration, Instant start,
                                               List<AgentResult> allResults, RunContext run) {
        run.iterationCount++;
        var candidates = model.candidateSupplier().get();
        var routingCtx = new RoutingContext<>(model.task(), candidates, context, iteration);
        var decision   = model.routing().route(routingCtx);

        notifyRoutingDecision(model, decision, candidates, run);

        if (decision instanceof RoutingDecision.Selected selected) {
            var results = dispatchAgents(model, selected.agents(), context, run);
            allResults.addAll(results);

            var prevState = run.lastAggregationResult instanceof AggregationResult.Partial partial
                    ? Optional.of(partial.nextState()) : Optional.<Object>empty();
            var aggCtx     = new AggregationContext<>(context, prevState);
            var aggregated = model.aggregation().aggregate(results, aggCtx);

            run.lastAggregationResult = aggregated;
            notifyAggregation(model, aggregated, run);
        } else if (decision instanceof RoutingDecision.SwarmAssignment assignment) {
            var results = dispatchAgents(model, assignment.agents(), context, run);
            allResults.addAll(results);

            var prevState = run.lastAggregationResult instanceof AggregationResult.Partial partial
                    ? Optional.of(partial.nextState()) : Optional.<Object>empty();
            var aggCtx     = new AggregationContext<>(context, prevState);
            var aggregated = model.aggregation().aggregate(results, aggCtx);

            run.lastAggregationResult = aggregated;
            notifyAggregation(model, aggregated, run);
        } else if (decision instanceof RoutingDecision.Unresolvable unresolvable) {
            var action = model.failurePolicy().onRoutingFailure();
            if (action == FailurePolicy.RoutingFailureAction.FAIL) {
                transition(model, new ExecutionState.Faulted(), run);
                return new ExecutionResult.Failed(unresolvable.reason(), null);
            } else if (action == FailurePolicy.RoutingFailureAction.ESCALATE) {
                transition(model, new ExecutionState.Complete(), run);
                return new ExecutionResult.Escalated(unresolvable.reason());
            }
        } else if (decision instanceof RoutingDecision.Escalate escalate) {
            transition(model, new ExecutionState.Complete(), run);
            return new ExecutionResult.Escalated(escalate.reason());
        } else if (decision instanceof RoutingDecision.Done done) {
            transition(model, new ExecutionState.Complete(), run);
            return new ExecutionResult.Completed(
                    done.result() != null ? done.result() : run.lastAggregationResult);
        }

        if (model.judgment() != null) {
            var judgmentCtx = new JudgmentContext<>(
                    context, allResults, run.lastAggregationResult, iteration, run.lastJudgmentFeedback);
            var judgmentDecision = model.judgment().evaluate(judgmentCtx);
            notifyJudgment(model, judgmentDecision, run);

            if (judgmentDecision instanceof JudgmentDecision.Rejected rejected) {
                run.lastJudgmentFeedback = rejected.feedback();
                return afterRejection(model, context, iteration, start, allResults, rejected, run);
            } else if (judgmentDecision instanceof JudgmentDecision.Escalated escalated) {
                transition(model, new ExecutionState.Complete(), run);
                return new ExecutionResult.Escalated(escalated.reason());
            } else {
                run.lastJudgmentFeedback = null;
            }
        }

        var elapsed = Duration.between(start, Instant.now());
        var termCtx = new TerminationContext<>(
                context, iteration + 1, elapsed, List.copyOf(allResults),
                Optional.ofNullable(run.lastAggregationResult));
        var termDecision = model.termination().evaluate(termCtx);

        notifyTermination(model, termDecision, run);

        if (termDecision instanceof TerminationDecision.Complete complete) {
            transition(model, new ExecutionState.Complete(), run);
            return new ExecutionResult.Completed(complete.result());
        } else if (termDecision instanceof TerminationDecision.Failed failed) {
            transition(model, new ExecutionState.Faulted(), run);
            return new ExecutionResult.Failed(failed.reason(), null);
        } else if (termDecision instanceof TerminationDecision.Escalate escalate) {
            transition(model, new ExecutionState.Complete(), run);
            return new ExecutionResult.Escalated(escalate.reason());
        }
        return null;
    }

    private ExecutionResult afterRejection(ExecutionModel<T> model, T context, int iteration,
                                           Instant start, List<AgentResult> allResults,
                                           JudgmentDecision.Rejected rejected, RunContext run) {
        var termCtx = new TerminationContext<>(
                context, iteration + 1, Duration.between(start, Instant.now()),
                List.copyOf(allResults), Optional.ofNullable(run.lastAggregationResult));
        var termDecision = model.termination().evaluate(termCtx);
        notifyTermination(model, termDecision, run);
        if (termDecision instanceof TerminationDecision.Continue) {
            return null;
        }
        if (termDecision instanceof TerminationDecision.Escalate escalate) {
            transition(model, new ExecutionState.Complete(), run);
            return new ExecutionResult.Escalated(escalate.reason());
        }
        transition(model, new ExecutionState.Faulted(), run);
        return new ExecutionResult.Failed(
                "Judgment rejected the result and no further iteration is allowed: "
                + rejected.feedback(), null);
    }

    protected List<AgentResult> dispatchAgents(ExecutionModel<T> model,
                                               List<AgentRef> agents,
                                               T context, RunContext run) {
        var activated = new ArrayList<AgentRef>();
        for (var agent : agents) {
            notifyAgentDispatched(model, agent, run);

            var activationCount      = run.activationCounts.getOrDefault(agent, 0);
            var consecutiveIdleCount = run.consecutiveIdleCounts.getOrDefault(agent, 0);
            var activationCtx = new ActivationContext<>(
                    null, context, agent, activationCount,
                    Optional.ofNullable(run.lastAggregationResult), consecutiveIdleCount);

            var shouldActivate = model.activation().shouldActivate(activationCtx);
            notifyActivation(model, agent, shouldActivate, run);

            if (!shouldActivate) {
                run.consecutiveIdleCounts.put(agent, consecutiveIdleCount + 1);
                continue;
            }

            run.consecutiveIdleCounts.put(agent, 0);
            run.activationCounts.put(agent, activationCount + 1);
            activated.add(agent);
        }

        if (isConcurrentPattern(model.patternType())) {
            return dispatchConcurrently(model, activated, context, run);
        }
        return dispatchSequentially(model, activated, context, run);
    }

    private boolean isConcurrentPattern(PatternType type) {
        return type != null && (type == PatternType.PARALLEL || type == PatternType.VOTING || type == PatternType.SWARM);
    }

    private List<AgentResult> dispatchConcurrently(ExecutionModel<T> model,
                                                   List<AgentRef> agents,
                                                   T context, RunContext run) {
        var unis = agents.stream()
                         .map(agent -> Uni.createFrom().item(() -> invokeAgent(model, agent, context, run))
                                          .runSubscriptionOn(Runnable::run))
                         .toList();
        var futures = unis.stream()
                          .map(uni -> java.util.concurrent.CompletableFuture.supplyAsync(() ->
                                                                                                 uni.await().indefinitely()))
                          .toList();
        var results = futures.stream()
                             .map(java.util.concurrent.CompletableFuture::join)
                             .toList();
        for (var result : results) {
            notifyAgentResult(model, result, run);
        }
        return results;
    }

    private List<AgentResult> dispatchSequentially(ExecutionModel<T> model,
                                                   List<AgentRef> agents,
                                                   T context, RunContext run) {
        var results = new ArrayList<AgentResult>();
        for (var agent : agents) {
            var result = invokeAgent(model, agent, context, run);
            results.add(result);
            notifyAgentResult(model, result, run);
        }
        return results;
    }


    protected AgentResult invokeAgent(ExecutionModel<T> model, AgentRef agent, T context, RunContext run) {
        transition(model, new ExecutionState.WaitingForAgent(agent), run);
        var start = Instant.now();
        try {
            var result  = invoker.invoke(agent, context).await().indefinitely();
            var elapsed = Duration.between(start, Instant.now());
            return new AgentResult(result.agent(), result.output(), elapsed, result.status());
        } catch (Exception e) {
            var elapsed = Duration.between(start, Instant.now());
            LOG.log(System.Logger.Level.WARNING, "Agent invocation failed", e);
            notifyFailure(model, agent, e, run);
            return new AgentResult(agent, e.getMessage(), elapsed, AgentResult.AgentResultStatus.FAILURE);
        }
    }

    protected void transition(ExecutionModel<T> model, ExecutionState newState, RunContext run) {
        var old = run.currentState.getAndSet(newState);
        notifyListenersSafely(model, l -> l.onStateTransition(old, newState));
    }


    private void notifyListenersSafely(ExecutionModel<T> model, java.util.function.Consumer<ExecutionEventListener> action) {
        for (var listener : model.listeners()) {
            try {
                action.accept(listener);
            } catch (Exception e) {
                LOG.log(System.Logger.Level.WARNING, "Listener threw exception, continuing", e);
            }
        }
    }

    protected void notifyExecutionStart(ExecutionModel<T> model, RunContext run) {notifyListenersSafely(model, l -> l.onExecutionStart(model));}

    protected void notifyExecutionComplete(ExecutionModel<T> model, ExecutionResult result, RunContext run) {
        var elapsed = Duration.between(run.executionStart, Instant.now());
        notifyListenersSafely(model, l -> l.onExecutionComplete(result, elapsed, run.iterationCount));
    }

    protected void notifyRoutingDecision(ExecutionModel<T> model,
                                         RoutingDecision decision,
                                         List<RoutingCandidate> candidates, RunContext run) {notifyListenersSafely(model, l -> l.onRoutingDecision(decision, candidates));}

    protected void notifyAggregation(ExecutionModel<T> model, AggregationResult result, RunContext run) {notifyListenersSafely(model, l -> l.onAggregation(result));}

    protected void notifyTermination(ExecutionModel<T> model, TerminationDecision decision, RunContext run) {notifyListenersSafely(model, l -> l.onTermination(decision));}

    protected void notifyAgentDispatched(ExecutionModel<T> model, AgentRef agent, RunContext run) {notifyListenersSafely(model, l -> l.onAgentDispatched(agent));}

    protected void notifyActivation(ExecutionModel<T> model, AgentRef agent, boolean activated, RunContext run) {notifyListenersSafely(model, l -> l.onActivation(agent, activated));}

    protected void notifyAgentResult(ExecutionModel<T> model, AgentResult result, RunContext run) {notifyListenersSafely(model, l -> l.onAgentResult(result));}

    protected void notifyJudgment(ExecutionModel<T> model, JudgmentDecision decision, RunContext run) {notifyListenersSafely(model, l -> l.onJudgment(decision));}

    protected void notifyFailure(ExecutionModel<T> model, AgentRef agent, Throwable cause, RunContext run) {notifyListenersSafely(model, l -> l.onFailure(agent, cause));}

    protected boolean isCancelled(RunContext run) {
        return run.isCancelled();
    }

    @Override
    public void cancel() {
        var run = activeRun;
        if (run != null) {
            run.cancelled = true;
        }
    }

    @Override
    public ExecutionState state() {
        var run = activeRun;
        return run != null ? run.currentState.get() : new ExecutionState.Idle();
    }
}
