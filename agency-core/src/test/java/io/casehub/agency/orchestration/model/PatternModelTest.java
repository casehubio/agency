package io.casehub.agency.orchestration.model;

import io.casehub.agency.orchestration.execution.PatternType;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PatternModelTest {

    @Test
    void sequenceModelsWithSameConfigAreEqual() {
        var config = new SharedPatternConfig(
            "test", null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("a1"), AgentModel.worker("a2")),
            null, null);

        var model1 = new PatternModel.Sequence(config);
        var model2 = new PatternModel.Sequence(config);

        assertThat(model1).isEqualTo(model2);
        assertThat(model1.patternType()).isEqualTo(PatternType.SEQUENCE);
    }

    @Test
    void debateModelCarriesTypeSpecificFields() {
        var config = new SharedPatternConfig(
            "debate-test", null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("debater1"), AgentModel.worker("debater2")),
            null, null);
        var judge = AgentModel.worker("judge");

        var model = new PatternModel.Debate(config, 5, judge);

        assertThat(model.maxRounds()).isEqualTo(5);
        assertThat(model.judge()).isEqualTo(judge);
        assertThat(model.patternType()).isEqualTo(PatternType.DEBATE);
    }

    @Test
    void agentModelVariantsHaveDistinctEquality() {
        var worker = AgentModel.worker("agent1");
        var external = new AgentModel.External("agent1", null, null, null);

        assertThat(worker).isNotEqualTo(external);
    }

    @Test
    void composedAgentCarriesNestedPattern() {
        var innerConfig = new SharedPatternConfig(
            "inner", null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("inner-agent")), null, null);
        var innerPattern = new PatternModel.Sequence(innerConfig);
        var composed = new AgentModel.Composed("composed", null, null, null, innerPattern);

        assertThat(composed.pattern()).isEqualTo(innerPattern);
    }

    @Test
    void sharedPatternConfigDefensiveCopiesAgentList() {
        var agents = new java.util.ArrayList<AgentModel>(List.of(AgentModel.worker("a1")));
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            agents, null, null);
        agents.add(AgentModel.worker("a2"));

        assertThat(config.agents()).hasSize(1);
    }

    @Test
    void channelAgentCarriesChannelId() {
        var channel = new AgentModel.Channel("ch-agent", null, null, null, "channel-123");
        assertThat(channel.channelId()).isEqualTo("channel-123");
    }

    @Test
    void strategyModelEqualityWorks() {
        assertThat(new RoutingModel.Sequential()).isEqualTo(new RoutingModel.Sequential());
        assertThat(new TerminationModel.MaxIterations(10))
            .isEqualTo(new TerminationModel.MaxIterations(10));
        assertThat(new TerminationModel.MaxIterations(10))
            .isNotEqualTo(new TerminationModel.MaxIterations(5));
    }

    @Test
    void allNinePatternTypesAreCovered() {
        var config = new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            List.of(AgentModel.worker("a")), null, null);

        assertThat(new PatternModel.Supervisor(config).patternType()).isEqualTo(PatternType.SUPERVISOR);
        assertThat(new PatternModel.Debate(config, 5, null).patternType()).isEqualTo(PatternType.DEBATE);
        assertThat(new PatternModel.Loop(config, 10, null).patternType()).isEqualTo(PatternType.LOOP);
        assertThat(new PatternModel.Parallel(config).patternType()).isEqualTo(PatternType.PARALLEL);
        assertThat(new PatternModel.Voting(config).patternType()).isEqualTo(PatternType.VOTING);
        assertThat(new PatternModel.Conditional(config, List.of(), null).patternType()).isEqualTo(PatternType.CONDITIONAL);
        assertThat(new PatternModel.Sequence(config).patternType()).isEqualTo(PatternType.SEQUENCE);
        assertThat(new PatternModel.Htn(config, null).patternType()).isEqualTo(PatternType.HTN);
        assertThat(new PatternModel.Swarm(config, null).patternType()).isEqualTo(PatternType.SWARM);
    }
}
