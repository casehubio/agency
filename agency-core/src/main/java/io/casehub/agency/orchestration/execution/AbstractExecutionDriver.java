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

            var failureResult = handleAgentFailures(model, results, run);
            if (failureResult != null) return failureResult;

            var prevState = run.lastAggregationResult instanceof AggregationResult.Partial partial
                    ? Optional.of(partial.nextState()) : Optional.<Object>empty();
            var aggCtx     = new AggregationContext<>(context, prevState);
            var aggregated = model.aggregation().aggregate(results, aggCtx);

            run.lastAggregationResult = aggregated;
            notifyAggregation(model, aggregated, run);

            if (aggregated instanceof AggregationResult.Deadlocked deadlocked) {
                return handleDeadlock(model, deadlocked, run);
            }
        } else if (decision instanceof RoutingDecision.SwarmAssignment assignment) {
            var results = dispatchAgents(model, assignment.agents(), context, run);
            allResults.addAll(results);

            var swarmFailureResult = handleAgentFailures(model, results, run);
            if (swarmFailureResult != null) return swarmFailureResult;

            var prevState = run.lastAggregationResult instanceof AggregationResult.Partial partial
                    ? Optional.of(partial.nextState()) : Optional.<Object>empty();
            var aggCtx     = new AggregationContext<>(context, prevState);
            var aggregated = model.aggregation().aggregate(results, aggCtx);

            run.lastAggregationResult = aggregated;
            notifyAggregation(model, aggregated, run);

            if (aggregated instanceof AggregationResult.Deadlocked deadlocked) {
                return handleDeadlock(model, deadlocked, run);
            }
        } else if (decision instanceof RoutingDecision.Unresolvable unresolvable) {
            var action = model.failurePolicy().onRoutingFailure();
            if (action == FailurePolicy.RoutingFailureAction.RETRY_BROADER) {
                LOG.log(System.Logger.Level.WARNING, "RETRY_BROADER not yet implemented, treating as FAIL");
            }
            if (action == FailurePolicy.RoutingFailureAction.FAIL
                    || action == FailurePolicy.RoutingFailureAction.RETRY_BROADER) {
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
        } else if (termDecision instanceof TerminationDecision.Cancelled cancelled) {
            transition(model, new ExecutionState.Cancelled(), run);
            return new ExecutionResult.Cancelled();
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
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = agents.stream()
                                .map(agent -> executor.submit(() -> invokeAgent(model, agent, context, run)))
                                .toList();
            var results = new ArrayList<AgentResult>(futures.size());
            for (var future : futures) {
                try {
                    results.add(future.get());
                } catch (java.util.concurrent.ExecutionException e) {
                    throw new RuntimeException(e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
            }
            for (var result : results) {
                notifyAgentResult(model, result, run);
            }
            return results;
        }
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
        if (agent instanceof AgentRef.ComposedAgent composed) {
            return invokeComposedAgent(composed, context, run);
        }

        var retryPolicy = model.failurePolicy().agentRetry();
        int maxRetries  = retryPolicy != null ? retryPolicy.maxRetries() : 0;

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            transition(model, new ExecutionState.WaitingForAgent(agent), run);
            var start = Instant.now();
            try {
                var result  = invoker.invoke(agent, context).await().indefinitely();
                var elapsed = Duration.between(start, Instant.now());
                return new AgentResult(result.agent(), result.output(), elapsed, result.status());
            } catch (Exception e) {
                var elapsed = Duration.between(start, Instant.now());
                if (attempt < maxRetries) {
                    LOG.log(System.Logger.Level.INFO,
                            "Agent invocation failed, retrying (attempt " + (attempt + 1) + "/" + maxRetries + ")", e);
                    applyBackoff(retryPolicy, attempt);
                    continue;
                }
                LOG.log(System.Logger.Level.WARNING,
                        "Agent invocation failed after " + (attempt + 1) + " attempts", e);
                notifyFailure(model, agent, e, run);
                return new AgentResult(agent, e.getMessage(), elapsed, AgentResult.AgentResultStatus.FAILURE);
            }
        }
        throw new IllegalStateException("unreachable");
    }

    @SuppressWarnings("unchecked")
    private AgentResult invokeComposedAgent(AgentRef.ComposedAgent composed, T context, RunContext parentRun) {
        var model = (ExecutionModel<Object>) (ExecutionModel<?>) composed.model();
        var start = Instant.now();

        ExecutionResult executionResult;
        if (model.backend() != null) {
            executionResult = model.backend().execute(model, context).await().indefinitely();
        } else {
            var nestedDriver = new OrchestratedDriver<>((AgentInvoker<Object>) invoker, parentRun);
            executionResult = nestedDriver.execute(model, context).await().indefinitely();
        }

        var elapsed = Duration.between(start, Instant.now());
        return switch (executionResult) {
            case ExecutionResult.Completed c -> new AgentResult(composed, c.result(), elapsed,
                                                                AgentResult.AgentResultStatus.SUCCESS);
            case ExecutionResult.Failed f -> new AgentResult(composed, f.reason(), elapsed,
                                                             AgentResult.AgentResultStatus.FAILURE);
            case ExecutionResult.Escalated e -> new AgentResult(composed, "Escalated: " + e.reason(),
                                                                elapsed, AgentResult.AgentResultStatus.FAILURE);
            case ExecutionResult.Cancelled ignored -> new AgentResult(composed, "Cancelled", elapsed,
                                                                      AgentResult.AgentResultStatus.FAILURE);
        };
    }

    private void applyBackoff(FailurePolicy.AgentRetryPolicy policy, int attempt) {
        if (policy.backoff() == null || policy.backoff().isZero()) {return;}
        long backoffMs = policy.backoff().toMillis();
        if (policy.backoffStrategy() == FailurePolicy.BackoffStrategy.EXPONENTIAL) {
            backoffMs = backoffMs * (1L << attempt);
        } else if (policy.backoffStrategy() == FailurePolicy.BackoffStrategy.EXPONENTIAL_WITH_JITTER) {
            backoffMs = backoffMs * (1L << attempt);
            backoffMs += (long) (Math.random() * backoffMs * 0.1);
        }
        try {Thread.sleep(backoffMs);} catch (InterruptedException e) {Thread.currentThread().interrupt();}
    }

    private ExecutionResult handleDeadlock(ExecutionModel<T> model,
                                           AggregationResult.Deadlocked deadlocked,
                                           RunContext run) {
        var action = model.failurePolicy().onDeadlock();
        return switch (action) {
            case FAIL -> {
                transition(model, new ExecutionState.Faulted(), run);
                yield new ExecutionResult.Failed(deadlocked.reason(), null);
            }
            case ESCALATE -> {
                transition(model, new ExecutionState.Complete(), run);
                yield new ExecutionResult.Escalated(deadlocked.reason());
            }
            case RETRY_DIFFERENT -> {
                LOG.log(System.Logger.Level.WARNING, "RETRY_DIFFERENT not yet implemented, treating as FAIL");
                transition(model, new ExecutionState.Faulted(), run);
                yield new ExecutionResult.Failed(deadlocked.reason(), null);
            }
        };
    }

    private ExecutionResult handleAgentFailures(ExecutionModel<T> model,
                                                List<AgentResult> results,
                                                RunContext run) {
        var failures = results.stream()
                              .filter(r -> r.status() == AgentResult.AgentResultStatus.FAILURE)
                              .toList();
        if (failures.isEmpty()) {return null;}

        var retryPolicy = model.failurePolicy().agentRetry();
        var onExhausted = retryPolicy != null ? retryPolicy.onExhausted() : FailurePolicy.AgentFailureAction.FAIL;

        return switch (onExhausted) {
            case FAIL -> {
                transition(model, new ExecutionState.Faulted(), run);
                yield new ExecutionResult.Failed(
                        "Agent(s) failed: " + failures.stream()
                                                      .map(f -> f.agent().name() + ": " + f.output())
                                                      .collect(java.util.stream.Collectors.joining("; ")),
                        null);
            }
            case ESCALATE -> {
                transition(model, new ExecutionState.Complete(), run);
                yield new ExecutionResult.Escalated("Agent(s) failed after retry exhaustion");
            }
            case SKIP -> null;
        };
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
