package io.casehub.agency.orchestration.swarm;

import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.invoke.StructuredAgentInvoker;
import io.casehub.agency.optimisation.prompt.SystemPromptCustomiser;
import io.casehub.agency.orchestration.aggregation.AggregationContext;
import io.casehub.agency.orchestration.aggregation.AggregationResult;
import io.casehub.agency.orchestration.aggregation.AggregationStrategy;
import io.casehub.platform.agent.budget.AutonomyBudgetPool;
import io.casehub.platform.agent.budget.BudgetGrant;
import io.casehub.platform.agent.budget.BudgetPriority;
import io.casehub.platform.agent.AgentProvider;
import io.casehub.platform.agent.AgentSessionConfig;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;

import io.casehub.agency.orchestration.topology.TokenRecordable;

public class CollectiveReasoningAggregation implements AggregationStrategy<SwarmContext>, TokenRecordable {

    private static final System.Logger LOG =
            System.getLogger(CollectiveReasoningAggregation.class.getName());

    private final           AgentProvider          agentProvider;
    private final @Nullable SystemPromptCustomiser promptCustomiser;
    private @Nullable       String                 variantSlot;
    private @Nullable       AutonomyBudgetPool     budgetPool;
    private @Nullable       LongConsumer tokenRecorder;


    public CollectiveReasoningAggregation(AgentProvider agentProvider,
                                          @Nullable SystemPromptCustomiser promptCustomiser) {
        this.agentProvider    = agentProvider;
        this.promptCustomiser = promptCustomiser;
    }


    public CollectiveReasoningAggregation(AgentProvider agentProvider) {
        this(agentProvider, null);
    }

    public void setBudgetPool(@Nullable AutonomyBudgetPool pool) {
        this.budgetPool = pool;
    }

    @Override
    public void setTokenRecorder(@Nullable LongConsumer recorder) {
        this.tokenRecorder = recorder;
    }


    public void setVariantSlot(@Nullable String variantSlot) {
        this.variantSlot = variantSlot;
    }


    @Override
    public AggregationResult aggregate(List<AgentResult> results,
                                       AggregationContext<SwarmContext> context) {
        if (results.isEmpty()) {
            return new AggregationResult.Resolved(new SwarmAggregationState(
                    List.of(), List.of(), List.of(), 0.0, List.of()));
        }

        if (budgetPool != null) {
            var grant = budgetPool.tryAcquire(BudgetPriority.RESERVED);
            if (grant instanceof BudgetGrant.Denied) {
                LOG.log(System.Logger.Level.WARNING, "LLM budget exhausted for aggregation — collecting without synthesis");
                return collectAllFallback(results);
            }
        }

        var prompt = buildSynthesisPrompt(results);
        if (promptCustomiser != null) {
            prompt = promptCustomiser.customise(prompt,
                                                io.casehub.agency.orchestration.swarm.prompt.SwarmPromptSignatures.COLLECTIVE_REASONING.id(),
                                                variantSlot != null ? variantSlot : "control");
        }
        var userMessage = "Synthesise these agent observations. Respond in JSON: " +
                          "{\"agreements\": [...], \"disagreements\": [...], " +
                          "\"complementaryObservations\": [...], \"confidence\": 0.0-1.0, " +
                          "\"minorityViewpoints\": [...]}";
        var config = AgentSessionConfig.of(prompt, userMessage);

        var invResult = StructuredAgentInvoker.invoke(agentProvider, config, SwarmAggregationState.class);
        if (invResult instanceof StructuredAgentInvoker.InvocationResult.Success<SwarmAggregationState> s) {
            long tokens = s.metadata().inputTokens() + s.metadata().outputTokens();
            if (tokenRecorder != null) {
                tokenRecorder.accept(tokens);
            } else if (budgetPool != null) {
                budgetPool.recordTokens("aggregation", tokens);
            }
            return new AggregationResult.Resolved(s.value());
        }

        StructuredAgentInvoker.InvocationMetadata failMeta = StructuredAgentInvoker.InvocationMetadata.EMPTY;
        if (invResult instanceof StructuredAgentInvoker.InvocationResult.ParseError<?> pe) {
            failMeta = pe.metadata();
        } else if (invResult instanceof StructuredAgentInvoker.InvocationResult.AgentError<?> ae) {
            failMeta = ae.metadata();
        }
        long failTokens = failMeta.inputTokens() + failMeta.outputTokens();
        if (failTokens > 0) {
            if (tokenRecorder != null) {
                tokenRecorder.accept(failTokens);
            } else if (budgetPool != null) {
                budgetPool.recordTokens("aggregation", failTokens);
            }
        }

        LOG.log(System.Logger.Level.WARNING, "Collective reasoning LLM call failed — collecting without synthesis");
        return collectAllFallback(results);
    }

    private String buildSynthesisPrompt(List<AgentResult> results) {
        var sb = new StringBuilder("You are synthesising observations from multiple swarm members.\n");
        sb.append("Your goal is multi-perspective analysis, NOT summarisation.\n\n");
        sb.append("Identify:\n");
        sb.append("- What the members agree on\n");
        sb.append("- Where they disagree and what evidence supports each position\n");
        sb.append("- What each member observes that others don't\n");
        sb.append("- Minority viewpoints that should be preserved\n\n");
        sb.append("## Agent Observations\n\n");

        for (var result : results) {
            sb.append("### %s\n".formatted(result.agent().name()));
            sb.append("%s\n\n".formatted(
                    result.output() != null ? result.output().toString() : "(no output)"));
        }

        return sb.toString();
    }

    private AggregationResult collectAllFallback(List<AgentResult> results) {
        var outputs = results.stream()
                             .map(r -> r.agent().name() + ": " + (r.output() != null ? r.output().toString() : ""))
                             .collect(Collectors.toList());
        return new AggregationResult.Resolved(new SwarmAggregationState(
                outputs, List.of(), List.of(), 0.0, List.of()));
    }
}
