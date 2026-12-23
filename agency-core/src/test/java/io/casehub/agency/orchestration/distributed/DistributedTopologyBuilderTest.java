package io.casehub.agency.orchestration.distributed;

import io.casehub.agency.orchestration.topology.DistributedTopology;
import io.casehub.api.model.coordination.AgentRole;
import io.casehub.api.model.coordination.StructuralRole;
import io.casehub.api.model.coordination.TopologyType;
import dev.langchain4j.model.chat.ChatModel;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DistributedTopologyBuilderTest {

    @Test
    void buildsTopologyWithCorrectDescriptor() {
        var topology = new DistributedTopologyBuilder()
                .chatModel(noOp())
                .agentRoles(Map.of(
                        "analyst", AgentRole.of("analysis", StructuralRole.PEER),
                        "researcher", AgentRole.of("research", StructuralRole.PEER)))
                .buildTopology();

        var descriptor = topology.describeTopology(UUID.randomUUID());
        assertThat(descriptor.topologyType()).isEqualTo(TopologyType.DISTRIBUTED);
        assertThat(descriptor.agentRoles()).hasSize(2);
        assertThat(descriptor.agentRoles()).containsKeys("analyst", "researcher");
    }

    @Test
    void requiresAgentProvider() {
        assertThatThrownBy(() -> new DistributedTopologyBuilder()
                .agentRoles(Map.of("a", AgentRole.of("r", StructuralRole.PEER)))
                .buildTopology())
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("chatModel");
    }

    @Test
    void requiresAtLeastOneRole() {
        assertThatThrownBy(() -> new DistributedTopologyBuilder()
                .chatModel(noOp())
                .buildTopology())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one");
    }

    @Test
    void defaultConvergenceThreshold() {
        var topology = new DistributedTopologyBuilder()
                .chatModel(noOp())
                .agentRoles(Map.of("a", AgentRole.of("r", StructuralRole.PEER)))
                .buildTopology();

        assertThat(topology.convergenceThreshold()).isEqualTo(0.8);
    }

    @Test
    void customConvergenceThreshold() {
        var topology = new DistributedTopologyBuilder()
                .chatModel(noOp())
                .agentRoles(Map.of("a", AgentRole.of("r", StructuralRole.PEER)))
                .convergenceThreshold(0.6)
                .buildTopology();

        assertThat(topology.convergenceThreshold()).isEqualTo(0.6);
    }

    @Test
    void modelOverrides() {
        var topology = new DistributedTopologyBuilder()
                .chatModel(noOp())
                .agentRoles(Map.of("a", AgentRole.of("r", StructuralRole.PEER)))
                .agentModelOverride("a", "claude-haiku")
                .buildTopology();

        assertThat(topology.modelOverrides()).containsEntry("a", "claude-haiku");
    }

    private static ChatModel noOp() {
        return mock(ChatModel.class);
    }
}
