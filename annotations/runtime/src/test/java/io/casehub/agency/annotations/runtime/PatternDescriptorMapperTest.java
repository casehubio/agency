package io.casehub.agency.annotations.runtime;

import io.casehub.agency.orchestration.execution.PatternType;
import io.casehub.agency.orchestration.model.AggregationModel;
import io.casehub.agency.orchestration.model.GovernanceModel;
import io.casehub.agency.orchestration.model.OversightModel;
import io.casehub.agency.orchestration.model.PatternModel;
import io.casehub.agency.orchestration.model.RoutingModel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PatternDescriptorMapperTest {

    @Test
    void mapsSequenceDescriptor() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("a1", null, null, null, false),
            new PatternDescriptor.AgentParticipant("a2", null, null, null, false));
        var descriptor = new PatternDescriptor(PatternType.SEQUENCE, Map.of(), participants, "seqBean", null);

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        assertThat(model).isInstanceOf(PatternModel.Sequence.class);
        assertThat(model.config().agents()).hasSize(2);
        assertThat(model.config().agents().get(0).name()).isEqualTo("a1");
        assertThat(model.config().agents().get(1).name()).isEqualTo("a2");
    }

    @Test
    void mapsDebateDescriptorWithJudge() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("d1", "debater", null, null, false),
            new PatternDescriptor.AgentParticipant("d2", "debater", null, null, false),
            new PatternDescriptor.AgentParticipant("j", "judge", null, null, true));
        var descriptor = new PatternDescriptor(PatternType.DEBATE, Map.of("maxRounds", 7), participants, "debateBean", null);

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        assertThat(model).isInstanceOf(PatternModel.Debate.class);
        var debate = (PatternModel.Debate) model;
        assertThat(debate.maxRounds()).isEqualTo(7);
        assertThat(debate.judge()).isNotNull();
        assertThat(debate.judge().name()).isEqualTo("j");
        assertThat(model.config().agents()).hasSize(2);
    }

    @Test
    void debateDefaultsMaxRoundsTo5WhenNotSpecified() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("d1", null, null, null, false),
            new PatternDescriptor.AgentParticipant("d2", null, null, null, false));
        var descriptor = new PatternDescriptor(PatternType.DEBATE, Map.of(), participants, "bean", null);

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        var debate = (PatternModel.Debate) model;
        assertThat(debate.maxRounds()).isEqualTo(5);
    }

    @Test
    void mapsLoopDescriptorWithMaxIterations() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("l1", null, null, null, false));
        var descriptor = new PatternDescriptor(PatternType.LOOP, Map.of("maxIterations", 25), participants, "loopBean", null);

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        assertThat(model).isInstanceOf(PatternModel.Loop.class);
        var loop = (PatternModel.Loop) model;
        assertThat(loop.maxIterations()).isEqualTo(25);
    }

    @Test
    void mapsVotingDescriptor() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("v1", null, null, null, false),
            new PatternDescriptor.AgentParticipant("v2", null, null, null, false),
            new PatternDescriptor.AgentParticipant("v3", null, null, null, false));
        var descriptor = new PatternDescriptor(PatternType.VOTING, Map.of(), participants, "voteBean", null);

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        assertThat(model).isInstanceOf(PatternModel.Voting.class);
        assertThat(model.config().agents()).hasSize(3);
    }

    @Test
    void mapsParallelDescriptor() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("p1", null, null, null, false),
            new PatternDescriptor.AgentParticipant("p2", null, null, null, false));
        var descriptor = new PatternDescriptor(PatternType.PARALLEL, Map.of(), participants, "parBean", null);

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        assertThat(model).isInstanceOf(PatternModel.Parallel.class);
        assertThat(model.config().agents()).hasSize(2);
    }

    @Test
    void mapsSupervisorDescriptor() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("s1", null, null, null, false));
        var descriptor = new PatternDescriptor(PatternType.SUPERVISOR, Map.of(), participants, "supBean", null);

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        assertThat(model).isInstanceOf(PatternModel.Supervisor.class);
    }

    @Test
    void prefersAgentIdOverLabelForName() {
        var participants = List.of(
            new PatternDescriptor.AgentParticipant("label1", null, null, "agent-id-1", false));
        var descriptor = new PatternDescriptor(PatternType.SEQUENCE, Map.of(), participants, "bean", null);

        PatternModel model = PatternDescriptorMapper.map(descriptor);

        assertThat(model.config().agents().get(0).name()).isEqualTo("agent-id-1");
    }

    @Test
    void supervisorWithRoutingAttributeMapsToRoutingModel() {
        var descriptor = new PatternDescriptor(
                PatternType.SUPERVISOR,
                Map.of("routing", "io.casehub.agency.orchestration.routing.RoundRobinRouting"),
                List.of(agent("analyst")),
                "testBean", null);
        var model = PatternDescriptorMapper.map(descriptor);
        assertThat(model.config().routing()).isInstanceOf(RoutingModel.RoundRobin.class);
    }

    @Test
    void votingWithAggregationAttributeMapsToAggregationModel() {
        var descriptor = new PatternDescriptor(
                PatternType.VOTING,
                Map.of("strategy", "io.casehub.agency.orchestration.aggregation.CollectAll"),
                List.of(agent("v1"), agent("v2")),
                "testBean", null);
        var model = PatternDescriptorMapper.map(descriptor);
        assertThat(model.config().aggregation()).isInstanceOf(AggregationModel.CollectAll.class);
    }

    @Test
    void emptyNameAgentThrows() {
        var descriptor = new PatternDescriptor(
                PatternType.SEQUENCE,
                Map.of(),
                List.of(new PatternDescriptor.AgentParticipant("", "", "", "", false)),
                "testBean", null);
        assertThatThrownBy(() -> PatternDescriptorMapper.map(descriptor))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("resolvable name");
    }

    @Test
    void governanceFlowsToSharedPatternConfig() {
        var governance = new GovernanceModel(
                new OversightModel("com.example.MyClassifier", true, List.of()),
                null, null, null);
        var descriptor = new PatternDescriptor(
                PatternType.SUPERVISOR,
                Map.of(),
                List.of(agent("worker1")),
                "testBean", governance);
        var model = PatternDescriptorMapper.map(descriptor);
        assertThat(model.config().governance()).isNotNull();
        assertThat(model.config().governance().oversight().classifier())
                .isEqualTo("com.example.MyClassifier");
    }

    private static PatternDescriptor.AgentParticipant agent(String name) {
        return new PatternDescriptor.AgentParticipant(name, "agent", "", name, false);
    }

}
