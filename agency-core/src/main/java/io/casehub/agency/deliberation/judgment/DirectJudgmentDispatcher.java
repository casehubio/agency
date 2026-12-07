package io.casehub.agency.deliberation.judgment;

import io.casehub.api.spi.judgment.CallerIdentity;
import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.execution.AgentInvoker;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class DirectJudgmentDispatcher implements JudgmentDispatcher {

    private final AgentInvoker<Object> invoker = AgentInvoker.defaultInvoker();
    private final Duration timeout;

    public DirectJudgmentDispatcher() {
        this(Duration.ofMinutes(5));
    }

    public DirectJudgmentDispatcher(Duration timeout) {
        this.timeout = Objects.requireNonNull(timeout);
    }

    @Override
    public JudgmentResponse dispatch(JudgmentDispatchRequest request) {
        AgentRef agentRef = request.caller().agentRef();
        if (agentRef == null) {
            throw new IllegalArgumentException(
                    "DirectJudgmentDispatcher requires CallerRef with non-null agentRef");
        }

        AgentResult result = invoker.invoke(agentRef, request.context().executionContext())
                                     .await().atMost(timeout);

        return mapResult(result, request.caller());
    }

    private JudgmentResponse mapResult(AgentResult result, CallerRef caller) {
        var callerIdentity = CallerIdentity.of(caller.id(), "agent");
        Object output = result.output();

        if (output instanceof JudgmentResponse jr) {
            return jr;
        }
        if (output instanceof Map<?, ?> map) {
            Object decision = map.get("decision");
            return new JudgmentResponse(decision, List.of(), callerIdentity);
        }
        return new JudgmentResponse(output, List.of(), callerIdentity);
    }
}
