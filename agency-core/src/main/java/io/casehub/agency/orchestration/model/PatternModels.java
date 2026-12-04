package io.casehub.agency.orchestration.model;

import io.casehub.agency.core.FailurePolicy;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class PatternModels {

    private PatternModels() {}

    public static SimpleBuilder<PatternModel.Sequence> sequence() {
        return new SimpleBuilder<>(config -> new PatternModel.Sequence(config));
    }

    public static SimpleBuilder<PatternModel.Parallel> parallel() {
        return new SimpleBuilder<>(config -> new PatternModel.Parallel(config));
    }

    public static SimpleBuilder<PatternModel.Voting> voting() {
        return new SimpleBuilder<>(config -> new PatternModel.Voting(config));
    }

    public static SimpleBuilder<PatternModel.Supervisor> supervisor() {
        return new SimpleBuilder<>(config -> new PatternModel.Supervisor(config));
    }

    public static DebateBuilder debate() {
        return new DebateBuilder();
    }

    public static LoopBuilder loop() {
        return new LoopBuilder();
    }

    public static ConditionalBuilder conditional() {
        return new ConditionalBuilder();
    }

    public static HtnBuilder htn() {
        return new HtnBuilder();
    }

    public static SwarmBuilder swarm() {
        return new SwarmBuilder();
    }

    @SuppressWarnings("unchecked")
    public abstract static sealed class AbstractBuilder<B extends AbstractBuilder<B>>
            permits SimpleBuilder, DebateBuilder, LoopBuilder, ConditionalBuilder, HtnBuilder, SwarmBuilder {

        protected @Nullable String name;
        protected @Nullable String description;
        protected @Nullable RoutingModel routing;
        protected @Nullable TerminationModel termination;
        protected @Nullable AggregationModel aggregation;
        protected @Nullable ActivationModel activation;
        protected @Nullable DecompositionModel decomposition;
        protected @Nullable FailurePolicy failurePolicy;
        protected @Nullable String task;
        protected List<AgentModel> agents = List.of();
        protected @Nullable JudgmentModel judgment;
        protected @Nullable GovernanceModel governance;

        public B name(String name) { this.name = name; return (B) this; }
        public B description(String description) { this.description = description; return (B) this; }
        public B routing(RoutingModel routing) { this.routing = routing; return (B) this; }
        public B termination(TerminationModel termination) { this.termination = termination; return (B) this; }
        public B aggregation(AggregationModel aggregation) { this.aggregation = aggregation; return (B) this; }
        public B activation(ActivationModel activation) { this.activation = activation; return (B) this; }
        public B decomposition(DecompositionModel decomposition) { this.decomposition = decomposition; return (B) this; }
        public B failurePolicy(FailurePolicy failurePolicy) { this.failurePolicy = failurePolicy; return (B) this; }
        public B task(String task) { this.task = task; return (B) this; }
        public B agents(AgentModel... agents) { this.agents = List.of(agents); return (B) this; }
        public B judgment(JudgmentModel judgment) { this.judgment = judgment; return (B) this; }
        public B governance(GovernanceModel governance) { this.governance = governance; return (B) this; }

        protected SharedPatternConfig buildConfig() {
            return new SharedPatternConfig(name, description, routing, termination,
                aggregation, activation, decomposition, failurePolicy, task,
                agents, judgment, governance);
        }
    }

    public static final class SimpleBuilder<M extends PatternModel> extends AbstractBuilder<SimpleBuilder<M>> {
        private final java.util.function.Function<SharedPatternConfig, M> factory;

        SimpleBuilder(java.util.function.Function<SharedPatternConfig, M> factory) {
            this.factory = factory;
        }

        public M build() {
            return factory.apply(buildConfig());
        }
    }

    public static final class DebateBuilder extends AbstractBuilder<DebateBuilder> {
        private int maxRounds = 5;
        private @Nullable AgentModel judge;

        public DebateBuilder maxRounds(int maxRounds) { this.maxRounds = maxRounds; return this; }
        public DebateBuilder judge(AgentModel judge) { this.judge = judge; return this; }

        public PatternModel.Debate build() {
            return new PatternModel.Debate(buildConfig(), maxRounds, judge);
        }
    }

    public static final class LoopBuilder extends AbstractBuilder<LoopBuilder> {
        private int maxIterations = 10;
        private @Nullable TerminationModel exitCondition;

        public LoopBuilder maxIterations(int maxIterations) { this.maxIterations = maxIterations; return this; }
        public LoopBuilder exitCondition(TerminationModel exitCondition) { this.exitCondition = exitCondition; return this; }

        public PatternModel.Loop build() {
            return new PatternModel.Loop(buildConfig(), maxIterations, exitCondition);
        }
    }

    public static final class ConditionalBuilder extends AbstractBuilder<ConditionalBuilder> {
        private final List<BranchModel> branches = new ArrayList<>();
        private @Nullable AgentModel defaultAgent;

        public ConditionalBuilder branch(String condition, AgentModel agent, @Nullable String description) {
            branches.add(new BranchModel(condition, agent, description));
            return this;
        }
        public ConditionalBuilder defaultAgent(AgentModel defaultAgent) { this.defaultAgent = defaultAgent; return this; }

        public PatternModel.Conditional build() {
            return new PatternModel.Conditional(buildConfig(), branches, defaultAgent);
        }
    }

    public static final class HtnBuilder extends AbstractBuilder<HtnBuilder> {
        private @Nullable TaskNodeModel rootTask;

        public HtnBuilder rootTask(TaskNodeModel rootTask) { this.rootTask = rootTask; return this; }

        public PatternModel.Htn build() {
            return new PatternModel.Htn(buildConfig(), rootTask);
        }
    }

    public static final class SwarmBuilder extends AbstractBuilder<SwarmBuilder> {
        private @Nullable SwarmConfigModel swarmConfig;

        public SwarmBuilder swarmConfig(SwarmConfigModel swarmConfig) { this.swarmConfig = swarmConfig; return this; }

        public PatternModel.Swarm build() {
            return new PatternModel.Swarm(buildConfig(), swarmConfig);
        }
    }
}
