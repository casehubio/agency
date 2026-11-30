package io.casehub.agency.orchestration.execution;

import org.jspecify.annotations.Nullable;

public class ChoreographedDriver<T> extends AbstractExecutionDriver<T> {

    private static final System.Logger LOG = System.getLogger(ChoreographedDriver.class.getName());

    private final @Nullable EventSource            eventSource;
    private final           EventConcurrencyPolicy policy;

    public ChoreographedDriver() {
        super();
        this.eventSource = null;
        this.policy      = EventConcurrencyPolicy.serialize();
    }

    public ChoreographedDriver(AgentInvoker<T> invoker) {
        super(invoker);
        this.eventSource = null;
        this.policy      = EventConcurrencyPolicy.serialize();
    }

    public ChoreographedDriver(AgentInvoker<T> invoker,
                               EventConcurrencyPolicy policy,
                               EventSource... sources) {
        super(invoker);
        this.policy      = policy;
        this.eventSource = sources.length == 0
                           ? null
                           : sources.length == 1 ? sources[0] : EventSource.merge(sources);
    }

    public void signal(DriverEvent event) {
        var run = getActiveRun();
        if (run != null) {
            run.eventQueue.add(event);
        } else {
            LOG.log(System.Logger.Level.DEBUG, "signal() discarded — no active execution");
        }
    }

    public void signal(String source) {
        signal(DriverEvent.signal(source));
    }

    @Override
    public void cancel() {
        super.cancel();
        var run = getActiveRun();
        if (run != null) {
            run.eventQueue.add(DriverEvent.signal("cancelled"));
        }
    }

    @Override
    protected ExecutionResult runLoop(ExecutionModel<T> model, T context, RunContext run) {
        EventSource.Cancellation subscription = null;
        try {
            if (eventSource != null) {
                subscription = eventSource.subscribe(run.eventQueue::add);
            }

            var start      = java.time.Instant.now();
            var allResults = new java.util.ArrayList<io.casehub.agency.core.AgentResult>();
            int iteration  = 0;

            while (!isCancelled(run)) {
                transition(model, new ExecutionState.WaitingForEvent(), run);

                policy.awaitEvents(run.eventQueue);

                if (isCancelled(run)) {break;}

                transition(model, new ExecutionState.Running(iteration), run);
                var result = executeIteration(model, context, iteration, start, allResults, run);
                if (result != null) {return result;}

                iteration++;
            }

            transition(model, new ExecutionState.Cancelled(), run);
            return new ExecutionResult.Cancelled();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            transition(model, new ExecutionState.Cancelled(), run);
            return new ExecutionResult.Cancelled();
        } finally {
            if (subscription != null) {
                subscription.cancel();
            }
        }
    }
}
