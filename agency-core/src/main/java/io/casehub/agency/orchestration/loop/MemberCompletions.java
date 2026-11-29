package io.casehub.agency.orchestration.loop;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.api.model.coordination.SwarmCoordinationEvent;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Reads the {@code member-completed} observations of a decision loop as agent results.
 *
 * <p>Two payload shapes reach a loop under that key: an {@link AgentResult} fed directly, and
 * the engine's {@link SwarmCoordinationEvent.MemberCompleted} that topologies forward from
 * swarm events. The engine event carries an untyped result, which may itself be an
 * {@code AgentResult}, any other output, or nothing.
 */
public final class MemberCompletions {

    public static final String KEY = "member-completed";

    private MemberCompletions() {}

    public static List<AgentResult> from(List<ObservationEvent> items) {
        return items.stream()
                .filter(e -> KEY.equals(e.key()))
                .map(e -> toAgentResult(e.value()))
                .toList();
    }

    static AgentResult toAgentResult(Object value) {
        if (value instanceof AgentResult result) {
            return result;
        }
        if (value instanceof SwarmCoordinationEvent.MemberCompleted completed) {
            if (completed.result() instanceof AgentResult result) {
                return result;
            }
            return AgentResult.success(memberRef(completed.agentId()), completed.result());
        }
        throw new IllegalArgumentException(
                "Unsupported " + KEY + " payload: "
                        + (value == null ? "null" : value.getClass().getName()));
    }

    /** Identifies the member that completed; it is a record of who, not something to invoke. */
    private static AgentRef memberRef(String agentId) {
        return AgentRef.external(agentId, input -> CompletableFuture.failedFuture(
                new UnsupportedOperationException(
                        "'" + agentId + "' identifies a completed swarm member and cannot be invoked")));
    }
}
