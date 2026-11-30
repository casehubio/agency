package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentResult;

import java.time.Instant;
import java.util.ArrayList;

public class OrchestratedDriver<T> extends AbstractExecutionDriver<T> {

    private final @org.jspecify.annotations.Nullable RunContext parentRun;

    public OrchestratedDriver() {
        super();
        this.parentRun = null;
    }

    public OrchestratedDriver(AgentInvoker<T> invoker) {
        super(invoker);
        this.parentRun = null;
    }

    OrchestratedDriver(AgentInvoker<T> invoker, RunContext parentRun) {
        super(invoker);
        this.parentRun = parentRun;
    }

    @Override
    RunContext createRunContext() {
        return parentRun != null ? new RunContext(parentRun) : new RunContext();
    }

    @Override
    protected ExecutionResult runLoop(ExecutionModel<T> model, T context, RunContext run) {
        var start      = Instant.now();
        var allResults = new ArrayList<AgentResult>();
        int iteration  = 0;

        while (!isCancelled(run)) {
            transition(model, new ExecutionState.Running(iteration), run);

            var result = executeIteration(model, context, iteration, start, allResults, run);
            if (result != null) {return result;}

            iteration++;
        }

        transition(model, new ExecutionState.Cancelled(), run);
        return new ExecutionResult.Cancelled();
    }
}
