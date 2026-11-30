package io.casehub.agency.orchestration.execution;

import io.casehub.agency.core.AgentResult;

import java.time.Instant;
import java.util.ArrayList;

public class OrchestratedDriver<T> extends AbstractExecutionDriver<T> {

    public OrchestratedDriver() {
        super();
    }

    public OrchestratedDriver(AgentInvoker<T> invoker) {
        super(invoker);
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
