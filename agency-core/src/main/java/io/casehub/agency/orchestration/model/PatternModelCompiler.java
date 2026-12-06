package io.casehub.agency.orchestration.model;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.ActivationRule;
import io.casehub.agency.orchestration.activation.MaxIterationsGuard;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.AggregationStrategy;
import io.casehub.agency.orchestration.aggregation.CollectAll;
import io.casehub.agency.orchestration.aggregation.MajorityVote;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.casehub.agency.orchestration.execution.ModelCustomizer;
import io.casehub.agency.orchestration.routing.FirstMatchRouting;
import io.casehub.agency.orchestration.routing.LlmSelectedRouting;
import io.casehub.agency.orchestration.routing.RoundRobinRouting;
import io.casehub.agency.orchestration.routing.RoutingStrategy;
import io.casehub.agency.orchestration.routing.SelectAllRouting;
import io.casehub.agency.orchestration.routing.SequentialRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.casehub.agency.orchestration.termination.TerminationCondition;
import io.casehub.engine.plan.DecompositionStrategy;
import io.casehub.platform.agent.AgentProvider;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public class PatternModelCompiler {

    private final @Nullable AgentProvider agentProvider;

    public PatternModelCompiler(@Nullable AgentProvider agentProvider) {
        this.agentProvider = agentProvider;
    }

    @SuppressWarnings("unchecked")
    public <T> ExecutionModel<T> compile(PatternModel model, AgentResolver resolver) {
        var candidates = resolveAgents(model.config().agents(), resolver);
        var config = model.config();

        RoutingStrategy<T> routing = (RoutingStrategy<T>) resolveRouting(
            config.routing(), model, candidates, resolver);
        TerminationCondition<T> termination = (TerminationCondition<T>) resolveTermination(
            config.termination(), model, resolver);
        AggregationStrategy<T> aggregation = (AggregationStrategy<T>) resolveAggregation(
            config.aggregation(), model);
        ActivationRule<T> activation = (ActivationRule<T>) resolveActivation(config.activation());
        DecompositionStrategy<T> decomposition = (DecompositionStrategy<T>) resolveDecomposition(
            config.decomposition());

        var failurePolicy = config.failurePolicy() != null ? config.failurePolicy() : FailurePolicy.defaults();
        var task = config.task() != null ? config.task() : "execution";

        var resolvedCandidates = List.copyOf(candidates);
        return new ExecutionModel<>(
            routing, decomposition, activation, aggregation, termination,
            () -> resolvedCandidates, failurePolicy, List.of(), task,
            model.patternType(), null, null
        );
    }

    @SuppressWarnings("unchecked")
    public <T> ExecutionModel<T> compile(PatternModel model, AgentResolver resolver,
                                         List<ModelCustomizer<T>> customizers) {
        ExecutionModel<T> result = compile(model, resolver);
        for (var customizer : customizers) {
            result = customizer.customize(result);
        }
        return result;
    }


    private List<RoutingCandidate> resolveAgents(List<AgentModel> agents, AgentResolver resolver) {
        var candidates = new ArrayList<RoutingCandidate>();
        for (var agent : agents) {
            AgentRef ref = resolver.resolve(agent);
            candidates.add(new RoutingCandidate(ref, null));
        }
        return candidates;
    }

    private RoutingStrategy<?> resolveRouting(@Nullable RoutingModel routing,
                                              PatternModel model,
                                              List<RoutingCandidate> candidates,
                                              AgentResolver resolver) {
        if (routing != null) {
            return instantiateRouting(routing);
        }
        return switch (model) {
            case PatternModel.Sequence ignored -> new SequentialRouting<>();
            case PatternModel.Parallel ignored -> new SelectAllRouting<>();
            case PatternModel.Loop ignored -> new RoundRobinRouting<>();
            case PatternModel.Conditional c -> buildConditionalRouting(c, candidates, resolver);
            case PatternModel.Supervisor ignored -> new FirstMatchRouting<>(candidate -> true);
            case PatternModel.Debate ignored -> new RoundRobinRouting<>();
            case PatternModel.Voting ignored -> new SelectAllRouting<>();
            case PatternModel.Htn ignored -> new SequentialRouting<>();
            case PatternModel.Swarm ignored -> {
                if (agentProvider == null) {
                    throw new IllegalStateException(
                        "Swarm pattern requires AgentProvider but none was supplied");
                }
                yield new FirstMatchRouting<>(candidate -> true);
            }
        };
    }

    private RoutingStrategy<?> instantiateRouting(RoutingModel routing) {
        return switch (routing) {
            case RoutingModel.Sequential ignored -> new SequentialRouting<>();
            case RoutingModel.RoundRobin ignored -> new RoundRobinRouting<>();
            case RoutingModel.FirstMatch ignored -> new FirstMatchRouting<>(candidate -> true);
            case RoutingModel.SelectAll ignored -> new SelectAllRouting<>();
            case RoutingModel.LlmSelected ignored -> {
                if (agentProvider == null) {
                    throw new IllegalStateException(
                        "LlmSelected routing requires AgentProvider but none was supplied");
                }
                yield new LlmSelectedRouting<>(agentProvider);
            }
        };
    }

    private RoutingStrategy<?> buildConditionalRouting(PatternModel.Conditional conditional,
                                                       List<RoutingCandidate> candidates,
                                                       AgentResolver resolver) {
        if (conditional.branches().isEmpty()) {
            return new FirstMatchRouting<>(candidate -> true);
        }
        for (var branch : conditional.branches()) {
            var resolvedAgent = resolver.resolve(branch.agent());
            if (candidates.stream().noneMatch(c -> c.ref().name().equals(resolvedAgent.name()))) {
                candidates.add(new RoutingCandidate(resolvedAgent, null));
            }
        }
        if (conditional.defaultAgent() != null) {
            var defaultRef = resolver.resolve(conditional.defaultAgent());
            if (candidates.stream().noneMatch(c -> c.ref().name().equals(defaultRef.name()))) {
                candidates.add(new RoutingCandidate(defaultRef, null));
            }
        }
        return new FirstMatchRouting<>(candidate -> true);
    }

    @SuppressWarnings("unchecked")
    private <T> TerminationCondition<T> resolveTermination(@Nullable TerminationModel termination,
                                                            PatternModel model,
                                                            AgentResolver resolver) {
        if (termination != null) {
            return instantiateTermination(termination, model, resolver);
        }
        return switch (model) {
            case PatternModel.Sequence s -> new MaxIterationsTermination<>(s.config().agents().size());
            case PatternModel.Parallel ignored -> new MaxIterationsTermination<>(1);
            case PatternModel.Loop l -> new MaxIterationsTermination<>(l.maxIterations());
            case PatternModel.Conditional ignored -> new MaxIterationsTermination<>(1);
            case PatternModel.Supervisor ignored -> new MaxIterationsTermination<>(10);
            case PatternModel.Debate d -> new MaxIterationsTermination<>(d.maxRounds());
            case PatternModel.Voting ignored -> new MaxIterationsTermination<>(1);
            case PatternModel.Htn ignored -> new MaxIterationsTermination<>(1);
            case PatternModel.Swarm ignored -> new MaxIterationsTermination<>(20);
        };
    }

    @SuppressWarnings("unchecked")
    private <T> TerminationCondition<T> instantiateTermination(TerminationModel termination,
                                                                PatternModel model,
                                                                AgentResolver resolver) {
        return switch (termination) {
            case TerminationModel.MaxIterations m -> new MaxIterationsTermination<>(m.max());
            case TerminationModel.GoalReached ignored ->
                throw new UnsupportedOperationException(
                    "GoalReached termination requires a predicate function — " +
                    "use the Java DSL (Patterns.*) or supply a compiled predicate");
            case TerminationModel.JudgeConvergence jc -> {
                AgentModel judgeModel = jc.judge();
                if (judgeModel == null && model instanceof PatternModel.Debate debate) {
                    judgeModel = debate.judge();
                }
                if (judgeModel == null) {
                    throw new IllegalStateException("JudgeConvergence requires a judge agent");
                }
                var judgeRef = resolver.resolve(judgeModel);
                yield new io.casehub.agency.orchestration.termination.JudgeConvergence<>(
                    judgeRef, jc.maxIterations());
            }
            case TerminationModel.Convergence ignored ->
                throw new UnsupportedOperationException(
                    "Convergence termination requires a state extraction function — " +
                    "use the Java DSL (Patterns.*) instead");
            case TerminationModel.Deadline dl ->
                new MaxIterationsTermination<>((int) Math.max(1, dl.timeout().toSeconds()));
            case TerminationModel.Composite c -> {
                TerminationCondition<T> composed = null;
                for (var sub : c.conditions()) {
                    var subCondition = (TerminationCondition<T>) instantiateTermination(sub, model, resolver);
                    if (composed == null) {
                        composed = subCondition;
                    } else {
                        composed = composed.or(subCondition);
                    }
                }
                yield composed != null ? composed : new MaxIterationsTermination<>(1);
            }
            case TerminationModel.AllAgreed ignored ->
                throw new UnsupportedOperationException(
                    "AllAgreed is a channel protocol condition — use ConversationOrchestrator");
            case TerminationModel.Supervisor ignored ->
                throw new UnsupportedOperationException(
                    "Supervisor termination is a channel protocol condition — use ConversationOrchestrator");
            case TerminationModel.Contested ignored ->
                throw new UnsupportedOperationException(
                    "Contested is a channel protocol condition — use ConversationOrchestrator");
            case TerminationModel.Accepted ignored ->
                throw new UnsupportedOperationException(
                    "Accepted is a negotiation protocol condition — use NegotiationProjection");
            case TerminationModel.TerminalOutcome ignored ->
                throw new UnsupportedOperationException(
                    "TerminalOutcome is a negotiation protocol condition — use NegotiationProjection");
        };
    }

    private AggregationStrategy<?> resolveAggregation(@Nullable AggregationModel aggregation,
                                                       PatternModel model) {
        if (aggregation != null) {
            return instantiateAggregation(aggregation);
        }
        return switch (model) {
            case PatternModel.Parallel ignored -> new CollectAll<>();
            case PatternModel.Debate ignored -> new CollectAll<>();
            case PatternModel.Voting ignored -> new MajorityVote<>();
            default -> new PassThrough<>();
        };
    }

    private AggregationStrategy<?> instantiateAggregation(AggregationModel aggregation) {
        return switch (aggregation) {
            case AggregationModel.PassThrough ignored -> new PassThrough<>();
            case AggregationModel.CollectAll ignored -> new CollectAll<>();
            case AggregationModel.MajorityVote ignored -> new MajorityVote<>();
            case AggregationModel.Auction ignored ->
                throw new UnsupportedOperationException(
                    "Auction aggregation requires a BidExtractor — use the Java DSL (Patterns.*)");
        };
    }

    private ActivationRule<?> resolveActivation(@Nullable ActivationModel activation) {
        if (activation == null) {
            return new OnExplicitDispatch<>();
        }
        return switch (activation) {
            case ActivationModel.OnExplicitDispatch ignored -> new OnExplicitDispatch<>();
            case ActivationModel.MaxIterationsGuard m -> new MaxIterationsGuard<>(m.maxIterations());
        };
    }

    private DecompositionStrategy<?> resolveDecomposition(@Nullable DecompositionModel decomposition) {
        if (decomposition == null) {
            return new IdentityDecomposition<>();
        }
        return switch (decomposition) {
            case DecompositionModel.Identity ignored -> new IdentityDecomposition<>();
            case DecompositionModel.Static ignored ->
                throw new UnsupportedOperationException("Static decomposition not yet supported via PatternModel");
            case DecompositionModel.Llm ignored ->
                throw new UnsupportedOperationException("LLM decomposition not yet supported via PatternModel");
            case DecompositionModel.Hybrid ignored ->
                throw new UnsupportedOperationException("Hybrid decomposition not yet supported via PatternModel");
            case DecompositionModel.CapabilityDependency ignored ->
                throw new UnsupportedOperationException("CapabilityDependency decomposition not yet supported via PatternModel");
            case DecompositionModel.Heuristic ignored ->
                throw new UnsupportedOperationException("Heuristic decomposition not yet supported via PatternModel");
            case DecompositionModel.ForwardReasoning ignored ->
                throw new UnsupportedOperationException("ForwardReasoning decomposition not yet supported via PatternModel");
            case DecompositionModel.Goap ignored ->
                throw new UnsupportedOperationException("GOAP decomposition not yet supported via PatternModel");
        };
    }
}
