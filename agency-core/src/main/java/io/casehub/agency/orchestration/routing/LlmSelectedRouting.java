package io.casehub.agency.orchestration.routing;

import io.casehub.agency.core.AgentCardSupport;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.core.invoke.StructuredAgentInvoker;
import io.casehub.agency.core.invoke.StructuredAgentInvoker.InvocationResult;
import dev.langchain4j.model.chat.ChatModel;

import java.util.List;
import java.util.function.Function;

/**
 * LLM-driven agent selection — asks a language model to pick the best agent
 * from a list of candidates for a given task.
 *
 * <p>The type parameter {@code T} flows typed through the entire execution
 * pipeline. The {@code stateRenderer} converts {@code T} to {@code String}
 * only at the LLM API boundary, preserving type safety everywhere else.
 *
 * @param <T> the execution state type
 */
public class LlmSelectedRouting<T> implements RoutingStrategy<T> {

    private static final System.Logger LOG = System.getLogger(LlmSelectedRouting.class.getName());

    private static final String SYSTEM_PROMPT = """
            You are an agent router. Given a task description and a list of available agents, \
            select the single best agent to handle the task.

            Respond with JSON only: {"agent": "<agent-name>", "reason": "<one sentence>"}

            If the task is already complete and no agent is needed, respond: {"agent": "done", "reason": "<why>"}

            Select based on the agent's capabilities, briefing, and domain expertise. \
            Choose the agent whose skills most closely match the task requirements.""";

    private final ChatModel chatModel;
    private final Function<T, String> stateRenderer;

    /**
     * Creates an LLM-selected routing strategy.
     *
     * @param chatModel the LLM provider for agent selection
     * @param stateRenderer converts typed state {@code T} to a String representation
     *                      for the LLM prompt — the only point where T is converted
     *                      to String
     */
    public LlmSelectedRouting(ChatModel chatModel, Function<T, String> stateRenderer) {
        this.chatModel = chatModel;
        this.stateRenderer = stateRenderer;
    }

    /**
     * Convenience constructor — defaults stateRenderer to {@code Object::toString}.
     */
    public LlmSelectedRouting(ChatModel chatModel) {
        this(chatModel, Object::toString);
    }

    @Override
    public RoutingDecision route(RoutingContext<T> context) {
        try {
            var userPrompt = buildUserPrompt(context);
            var result = StructuredAgentInvoker.invokeRaw(chatModel, SYSTEM_PROMPT, userPrompt);
            if (result instanceof InvocationResult.AgentError<?> err) {
                return new RoutingDecision.Unresolvable("LLM routing failed: " + err.reason());
            }
            if (result instanceof InvocationResult.ParseError<?>) {
                return new RoutingDecision.Unresolvable("Could not parse LLM routing response");
            }
            var node = ((InvocationResult.Success<com.fasterxml.jackson.databind.JsonNode>) result).value();
            return parseSelection(node, context.candidates());
        } catch (Exception e) {
            LOG.log(System.Logger.Level.WARNING, "LLM routing failed", e);
            return new RoutingDecision.Unresolvable("LLM routing failed: " + e.getMessage());
        }
    }

    private String buildUserPrompt(RoutingContext<T> context) {
        var sb = new StringBuilder();
        sb.append("Task: ").append(context.task()).append("\n\n");

        if (context.state() != null) {
            sb.append("Current state:\n").append(stateRenderer.apply(context.state())).append("\n\n");
        }

        sb.append("Available agents:\n");
        for (int i = 0; i < context.candidates().size(); i++) {
            sb.append(buildAgentCard(context.candidates().get(i), i)).append("\n");
        }
        return sb.toString();
    }

    private String buildAgentCard(RoutingCandidate candidate, int index) {
        return AgentCardSupport.buildCard(candidate, index);
    }

    static String candidateName(RoutingCandidate candidate, int index) {
        return AgentCardSupport.candidateName(candidate, index);
    }

    private RoutingDecision parseSelection(com.fasterxml.jackson.databind.JsonNode node, List<RoutingCandidate> candidates) {
        var agentNode = node.get("agent");
        if (agentNode == null || !agentNode.isTextual()) {
            return new RoutingDecision.Unresolvable("No agent field in LLM response");
        }
        var agentName = agentNode.asText();
        var reason    = node.has("reason") ? node.get("reason").asText() : null;

        if ("done".equalsIgnoreCase(agentName)) {
            return new RoutingDecision.Done(reason);
        }
        for (int i = 0; i < candidates.size(); i++) {
            var name = candidateName(candidates.get(i), i);
            if (name.equals(agentName)) {
                return new RoutingDecision.Selected(List.of(candidates.get(i).ref()), reason);
            }
        }
        return new RoutingDecision.Unresolvable("LLM selected unknown agent: " + agentName);
    }

}
