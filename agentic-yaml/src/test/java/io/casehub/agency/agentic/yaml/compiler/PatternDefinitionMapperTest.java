package io.casehub.agency.agentic.yaml.compiler;

import io.casehub.agency.agentic.yaml.spec.AgentRefSpec;
import io.casehub.agency.agentic.yaml.spec.AggregationSpec;
import io.casehub.agency.agentic.yaml.spec.BranchSpec;
import io.casehub.agency.agentic.yaml.spec.GovernanceSpec;
import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import io.casehub.agency.agentic.yaml.spec.RoutingSpec;
import io.casehub.agency.agentic.yaml.spec.TerminationSpec;
import io.casehub.agency.orchestration.model.AgentModel;
import io.casehub.agency.orchestration.model.AggregationModel;
import io.casehub.agency.orchestration.model.PatternModel;
import io.casehub.agency.orchestration.model.RoutingModel;
import io.casehub.agency.orchestration.model.TerminationModel;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PatternDefinitionMapperTest {

    @Test
    void mapsSequenceDefinition() {
        var agents = List.<AgentRefSpec>of(
            new AgentRefSpec.Worker("a1", null, null, null),
            new AgentRefSpec.Worker("a2", null, null, null));
        var def = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model).isInstanceOf(PatternModel.Sequence.class);
        assertThat(model.config().agents()).hasSize(2);
        assertThat(model.config().agents().get(0)).isInstanceOf(AgentModel.Worker.class);
        assertThat(model.config().agents().get(0).name()).isEqualTo("a1");
    }

    @Test
    void mapsSupervisorDefinition() {
        var agents = List.<AgentRefSpec>of(new AgentRefSpec.Worker("s1", null, null, null));
        var def = new PatternDefinition.Supervisor(null, null, null, null, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model).isInstanceOf(PatternModel.Supervisor.class);
    }

    @Test
    void mapsDebateDefinitionWithJudgeAndMaxRounds() {
        var agents = List.<AgentRefSpec>of(
            new AgentRefSpec.Worker("d1", null, null, null),
            new AgentRefSpec.Worker("d2", null, null, null));
        var judge = new AgentRefSpec.Worker("judge", null, null, null);
        var def = new PatternDefinition.Debate(null, null, null, null, null, null,
            null, null, null, agents, null, null, judge, 7);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model).isInstanceOf(PatternModel.Debate.class);
        var debate = (PatternModel.Debate) model;
        assertThat(debate.maxRounds()).isEqualTo(7);
        assertThat(debate.judge()).isNotNull();
        assertThat(debate.judge().name()).isEqualTo("judge");
    }

    @Test
    void mapsChannelAgentWithChannelId() {
        var agents = List.<AgentRefSpec>of(
            new AgentRefSpec.Channel("ch", "chan-123", null, null, null));
        var def = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        var agent = model.config().agents().get(0);
        assertThat(agent).isInstanceOf(AgentModel.Channel.class);
        assertThat(((AgentModel.Channel) agent).channelId()).isEqualTo("chan-123");
    }

    @Test
    void mapsComposedAgentRecursively() {
        var innerAgents = List.<AgentRefSpec>of(new AgentRefSpec.Worker("inner", null, null, null));
        var inner = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, innerAgents, null, null);
        var agents = List.<AgentRefSpec>of(
            new AgentRefSpec.Composed("comp", null, null, null, inner));
        var def = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        var agent = model.config().agents().get(0);
        assertThat(agent).isInstanceOf(AgentModel.Composed.class);
        assertThat(((AgentModel.Composed) agent).pattern()).isInstanceOf(PatternModel.Sequence.class);
    }

    @Test
    void mapsRoutingSpec() {
        var agents = List.<AgentRefSpec>of(new AgentRefSpec.Worker("a", null, null, null));
        var routing = new RoutingSpec.RoundRobin();
        var def = new PatternDefinition.Sequence(null, null, routing, null, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model.config().routing()).isEqualTo(new RoutingModel.RoundRobin());
    }

    @Test
    void mapsTerminationSpecList() {
        var agents = List.<AgentRefSpec>of(new AgentRefSpec.Worker("a", null, null, null));
        var terminations = List.<TerminationSpec>of(
            new TerminationSpec.MaxIterations(10),
            new TerminationSpec.MaxIterations(20));
        var def = new PatternDefinition.Sequence(null, null, null, terminations, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model.config().termination()).isInstanceOf(TerminationModel.Composite.class);
        var composite = (TerminationModel.Composite) model.config().termination();
        assertThat(composite.conditions()).hasSize(2);
    }

    @Test
    void mapsSingleTerminationSpecWithoutComposite() {
        var agents = List.<AgentRefSpec>of(new AgentRefSpec.Worker("a", null, null, null));
        var terminations = List.<TerminationSpec>of(new TerminationSpec.MaxIterations(10));
        var def = new PatternDefinition.Sequence(null, null, null, terminations, null, null,
            null, null, null, agents, null, null);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model.config().termination()).isEqualTo(new TerminationModel.MaxIterations(10));
    }

    @Test
    void mapsGovernance() {
        var agents = List.<AgentRefSpec>of(new AgentRefSpec.Worker("a", null, null, null));
        var governance = new GovernanceSpec(
            new GovernanceSpec.OversightSpec("classifier-name", true, null),
            null, null, null);
        var def = new PatternDefinition.Sequence(null, null, null, null, null, null,
            null, null, null, agents, null, governance);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model.config().governance()).isNotNull();
        assertThat(model.config().governance().oversight()).isNotNull();
        assertThat(model.config().governance().oversight().classifier()).isEqualTo("classifier-name");
    }

    @Test
    void mapsLoopWithExitCondition() {
        var agents = List.<AgentRefSpec>of(new AgentRefSpec.Worker("a", null, null, null));
        var def = new PatternDefinition.Loop(null, null, null, null, null, null,
            null, null, null, agents, null, null, 25, "done == true");

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model).isInstanceOf(PatternModel.Loop.class);
        var loop = (PatternModel.Loop) model;
        assertThat(loop.maxIterations()).isEqualTo(25);
        assertThat(loop.exitCondition()).isNotNull();
        assertThat(loop.exitCondition()).isInstanceOf(TerminationModel.GoalReached.class);
    }

    @Test
    void mapsConditionalWithBranches() {
        var agents = List.<AgentRefSpec>of(new AgentRefSpec.Worker("a", null, null, null));
        var branches = List.of(
            new BranchSpec("x > 10", new AgentRefSpec.Worker("high", null, null, null), "high value"),
            new BranchSpec("x <= 10", new AgentRefSpec.Worker("low", null, null, null), null));
        var def = new PatternDefinition.Conditional(null, null, null, null, null, null,
            null, null, null, agents, null, null, branches);

        PatternModel model = PatternDefinitionMapper.map(def);

        assertThat(model).isInstanceOf(PatternModel.Conditional.class);
        var cond = (PatternModel.Conditional) model;
        assertThat(cond.branches()).hasSize(2);
        assertThat(cond.branches().get(0).condition()).isEqualTo("x > 10");
        assertThat(cond.branches().get(0).agent().name()).isEqualTo("high");
    }
}
