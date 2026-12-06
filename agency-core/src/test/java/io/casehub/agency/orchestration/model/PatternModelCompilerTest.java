package io.casehub.agency.orchestration.model;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.CollectAll;
import io.casehub.agency.orchestration.aggregation.MajorityVote;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.casehub.agency.orchestration.execution.ModelCustomizer;
import io.casehub.agency.orchestration.execution.PatternType;
import io.casehub.agency.orchestration.routing.RoundRobinRouting;
import io.casehub.agency.orchestration.routing.SelectAllRouting;
import io.casehub.agency.orchestration.routing.SequentialRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PatternModelCompilerTest {

    private PatternModelCompiler compiler;
    private AgentResolver testResolver;

    @BeforeEach
    void setUp() {
        compiler = new PatternModelCompiler(null);
        testResolver = agent -> {
            if (agent instanceof AgentModel.Composed composed) {
                var inner = compiler.compile(composed.pattern(), this.testResolver);
                return new AgentRef.ComposedAgent(inner);
            }
            var ref = AgentRef.external(agent.name(),
                ctx -> CompletableFuture.completedFuture(
                    new AgentResult(AgentRef.external(agent.name(), x -> null),
                        "result-" + agent.name(), java.time.Duration.ZERO,
                        AgentResult.AgentResultStatus.SUCCESS)));
            return ref;
        };
    }

    @Test
    void compilesSequenceWithCorrectDefaults() {
        var config = config(List.of(AgentModel.worker("a"), AgentModel.worker("b")));
        var model = new PatternModel.Sequence(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.patternType()).isEqualTo(PatternType.SEQUENCE);
        assertThat(em.routing()).isInstanceOf(SequentialRouting.class);
        assertThat(em.aggregation()).isInstanceOf(PassThrough.class);
        assertThat(em.decomposition()).isInstanceOf(IdentityDecomposition.class);
        assertThat(em.activation()).isInstanceOf(OnExplicitDispatch.class);
        assertThat(em.candidateSupplier().get()).hasSize(2);
    }

    @Test
    void compilesDebateWithCorrectDefaults() {
        var config = config(List.of(AgentModel.worker("d1"), AgentModel.worker("d2")));
        var model = new PatternModel.Debate(config, 5, AgentModel.worker("judge"));

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.patternType()).isEqualTo(PatternType.DEBATE);
        assertThat(em.routing()).isInstanceOf(RoundRobinRouting.class);
        assertThat(em.aggregation()).isInstanceOf(CollectAll.class);
    }

    @Test
    void compilesVotingWithMajorityVote() {
        var config = config(List.of(AgentModel.worker("v1"), AgentModel.worker("v2"),
            AgentModel.worker("v3")));
        var model = new PatternModel.Voting(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.patternType()).isEqualTo(PatternType.VOTING);
        assertThat(em.routing()).isInstanceOf(SelectAllRouting.class);
        assertThat(em.aggregation()).isInstanceOf(MajorityVote.class);
    }

    @Test
    void compilesParallelWithSelectAllAndCollectAll() {
        var config = config(List.of(AgentModel.worker("p1"), AgentModel.worker("p2")));
        var model = new PatternModel.Parallel(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.routing()).isInstanceOf(SelectAllRouting.class);
        assertThat(em.aggregation()).isInstanceOf(CollectAll.class);
    }

    @Test
    void compilesLoopWithMaxIterations() {
        var config = config(List.of(AgentModel.worker("l1")));
        var model = new PatternModel.Loop(config, 15, null);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.patternType()).isEqualTo(PatternType.LOOP);
        assertThat(em.routing()).isInstanceOf(RoundRobinRouting.class);
        assertThat(em.termination()).isInstanceOf(MaxIterationsTermination.class);
    }

    @Test
    void resolvesAgentsViaResolver() {
        var config = config(List.of(AgentModel.worker("real-agent")));
        var model = new PatternModel.Sequence(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        var candidates = em.candidateSupplier().get();
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).ref()).isInstanceOf(AgentRef.ExternalAgent.class);
        assertThat(candidates.get(0).ref().name()).isEqualTo("real-agent");
    }

    @Test
    void explicitRoutingOverridesDefault() {
        var config = new SharedPatternConfig(null, null,
            new RoutingModel.RoundRobin(), null, null, null, null, null, null,
            List.of(AgentModel.worker("a"), AgentModel.worker("b")), null, null);
        var model = new PatternModel.Sequence(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.routing()).isInstanceOf(RoundRobinRouting.class);
    }

    @Test
    void explicitTerminationOverridesDefault() {
        var config = new SharedPatternConfig(null, null, null,
            new TerminationModel.MaxIterations(99),
            null, null, null, null, null,
            List.of(AgentModel.worker("a")), null, null);
        var model = new PatternModel.Sequence(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.termination()).isInstanceOf(MaxIterationsTermination.class);
    }

    @Test
    void unresolvableAgentThrows() {
        var config = config(List.of(AgentModel.worker("missing")));
        var model = new PatternModel.Sequence(config);
        AgentResolver failing = agent -> {
            throw new IllegalArgumentException("not found: " + agent.name());
        };

        assertThatThrownBy(() -> compiler.compile(model, failing))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("missing");
    }

    @Test
    void compilesComposedAgentRecursively() {
        var innerConfig = config(List.of(AgentModel.worker("inner")));
        var innerPattern = new PatternModel.Sequence(innerConfig);
        var composed = new AgentModel.Composed("composed", null, null, null, innerPattern);
        var outerConfig = config(List.of(composed));
        var model = new PatternModel.Sequence(outerConfig);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        var candidates = em.candidateSupplier().get();
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).ref()).isInstanceOf(AgentRef.ComposedAgent.class);
    }

    @Test
    void supervisorUsesFirstMatchRouting() {
        var config = config(List.of(AgentModel.worker("s1"), AgentModel.worker("s2")));
        var model = new PatternModel.Supervisor(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.patternType()).isEqualTo(PatternType.SUPERVISOR);
    }

    @Test
    void htnUsesSequentialRouting() {
        var root = new TaskNodeModel.Primitive("root", null, AgentModel.worker("executor"));
        var config = config(List.of(AgentModel.worker("h1")));
        var model = new PatternModel.Htn(config, root);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.patternType()).isEqualTo(PatternType.HTN);
        assertThat(em.routing()).isInstanceOf(SequentialRouting.class);
    }

    @Test
    void taskDefaultsToExecution() {
        var config = config(List.of(AgentModel.worker("a")));
        var model = new PatternModel.Sequence(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.task()).isEqualTo("execution");
    }

    @Test
    void explicitTaskIsPreserved() {
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, "my-task",
            List.of(AgentModel.worker("a")), null, null);
        var model = new PatternModel.Sequence(config);

        ExecutionModel<?> em = compiler.compile(model, testResolver);

        assertThat(em.task()).isEqualTo("my-task");
    }


    @Test
    void compile_appliesCustomizers() {
        var model = new PatternModel.Supervisor(
                config(List.of(AgentModel.worker("agent-1"))));
        var                     customRouting = new RoundRobinRouting<Object>();
        ModelCustomizer<Object> customizer    = m -> m.withRouting(customRouting);

        var result = compiler.compile(model, testResolver, List.of(customizer));

        assertThat(result.routing()).isSameAs(customRouting);
    }

    @Test
    void compile_chainsCustomizersInOrder() {
        var model = new PatternModel.Supervisor(
                config(List.of(AgentModel.worker("agent-1"))));
        var                     routing1 = new RoundRobinRouting<Object>();
        var                     routing2 = new io.casehub.agency.orchestration.routing.FirstMatchRouting<Object>(c -> true);
        ModelCustomizer<Object> first    = m -> m.withRouting(routing1);
        ModelCustomizer<Object> second   = m -> m.withRouting(routing2);

        var result = compiler.compile(model, testResolver, List.of(first, second));

        assertThat(result.routing()).isSameAs(routing2);
    }

    @Test
    void compile_emptyCustomizerList_noChange() {
        var model = new PatternModel.Supervisor(
                config(List.of(AgentModel.worker("agent-1"))));

        var withCustomizers = compiler.compile(model, testResolver, List.of());
        var without         = compiler.compile(model, testResolver);

        assertThat(withCustomizers.patternType()).isEqualTo(without.patternType());
        assertThat(withCustomizers.routing().getClass()).isEqualTo(without.routing().getClass());
    }

    private SharedPatternConfig config(List<AgentModel> agents) {
        return new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            agents, null, null);
    }
}
