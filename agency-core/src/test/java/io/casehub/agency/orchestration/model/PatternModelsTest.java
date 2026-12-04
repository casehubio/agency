package io.casehub.agency.orchestration.model;

import io.casehub.agency.orchestration.execution.PatternType;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PatternModelsTest {

    @Test
    void sequenceBuilderProducesCorrectModel() {
        PatternModel model = PatternModels.sequence()
            .agents(AgentModel.worker("a"), AgentModel.worker("b"))
            .task("test-task")
            .build();

        assertThat(model).isInstanceOf(PatternModel.Sequence.class);
        assertThat(model.patternType()).isEqualTo(PatternType.SEQUENCE);
        assertThat(model.config().agents()).hasSize(2);
        assertThat(model.config().task()).isEqualTo("test-task");
    }

    @Test
    void debateBuilderSetsTypeSpecificFields() {
        var judge = AgentModel.worker("judge");
        PatternModel model = PatternModels.debate()
            .agents(AgentModel.worker("d1"), AgentModel.worker("d2"))
            .maxRounds(7)
            .judge(judge)
            .build();

        assertThat(model).isInstanceOf(PatternModel.Debate.class);
        var debate = (PatternModel.Debate) model;
        assertThat(debate.maxRounds()).isEqualTo(7);
        assertThat(debate.judge()).isEqualTo(judge);
    }

    @Test
    void loopBuilderSetsMaxIterationsAndExitCondition() {
        PatternModel model = PatternModels.loop()
            .agents(AgentModel.worker("l1"))
            .maxIterations(20)
            .exitCondition(new TerminationModel.GoalReached("done == true"))
            .build();

        assertThat(model).isInstanceOf(PatternModel.Loop.class);
        var loop = (PatternModel.Loop) model;
        assertThat(loop.maxIterations()).isEqualTo(20);
        assertThat(loop.exitCondition()).isNotNull();
    }

    @Test
    void conditionalBuilderSetsBranches() {
        PatternModel model = PatternModels.conditional()
            .agents(AgentModel.worker("c1"))
            .branch("x > 10", AgentModel.worker("high"), "high value")
            .branch("x <= 10", AgentModel.worker("low"), null)
            .defaultAgent(AgentModel.worker("fallback"))
            .build();

        assertThat(model).isInstanceOf(PatternModel.Conditional.class);
        var cond = (PatternModel.Conditional) model;
        assertThat(cond.branches()).hasSize(2);
        assertThat(cond.defaultAgent()).isNotNull();
    }

    @Test
    void htnBuilderSetsRootTask() {
        var root = new TaskNodeModel.Primitive("root", null, AgentModel.worker("executor"));
        PatternModel model = PatternModels.htn()
            .agents(AgentModel.worker("h1"))
            .rootTask(root)
            .build();

        assertThat(model).isInstanceOf(PatternModel.Htn.class);
        assertThat(((PatternModel.Htn) model).rootTask()).isEqualTo(root);
    }

    @Test
    void builderSupportsExplicitStrategyOverrides() {
        PatternModel model = PatternModels.sequence()
            .agents(AgentModel.worker("a"))
            .routing(new RoutingModel.RoundRobin())
            .termination(new TerminationModel.MaxIterations(50))
            .aggregation(new AggregationModel.CollectAll())
            .build();

        assertThat(model.config().routing()).isEqualTo(new RoutingModel.RoundRobin());
        assertThat(model.config().termination()).isEqualTo(new TerminationModel.MaxIterations(50));
        assertThat(model.config().aggregation()).isEqualTo(new AggregationModel.CollectAll());
    }

    @Test
    void twoIdenticalBuilderCallsProduceEqualModels() {
        var model1 = PatternModels.debate()
            .agents(AgentModel.worker("d1"), AgentModel.worker("d2"))
            .maxRounds(5)
            .judge(AgentModel.worker("j"))
            .build();

        var model2 = PatternModels.debate()
            .agents(AgentModel.worker("d1"), AgentModel.worker("d2"))
            .maxRounds(5)
            .judge(AgentModel.worker("j"))
            .build();

        assertThat(model1).isEqualTo(model2);
    }

    @Test
    void parallelBuilder() {
        PatternModel model = PatternModels.parallel()
            .agents(AgentModel.worker("p1"), AgentModel.worker("p2"))
            .build();

        assertThat(model).isInstanceOf(PatternModel.Parallel.class);
    }

    @Test
    void votingBuilder() {
        PatternModel model = PatternModels.voting()
            .agents(AgentModel.worker("v1"), AgentModel.worker("v2"))
            .build();

        assertThat(model).isInstanceOf(PatternModel.Voting.class);
    }

    @Test
    void supervisorBuilder() {
        PatternModel model = PatternModels.supervisor()
            .agents(AgentModel.worker("s1"))
            .build();

        assertThat(model).isInstanceOf(PatternModel.Supervisor.class);
    }

    @Test
    void swarmBuilder() {
        PatternModel model = PatternModels.swarm()
            .agents(AgentModel.worker("sw1"))
            .build();

        assertThat(model).isInstanceOf(PatternModel.Swarm.class);
    }
}
