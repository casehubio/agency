package io.casehub.agency.orchestration.distributed;

import io.casehub.api.model.coordination.SwarmCoordinationEvent;
import io.casehub.agency.orchestration.topology.DistributedTopology;
import io.casehub.api.model.coordination.AgentRole;
import io.casehub.api.model.coordination.StructuralRole;
import io.casehub.api.model.coordination.TopologyType;
import io.casehub.api.model.stigmergy.SwarmProgress;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DistributedCoordinationIntegrationTest {

    @Test
    void builderCreatesWorkingTopologyEndToEnd() {
        var chatModel = returning("""
            {"signals": [{"name": "need-capacity:analysis", "strength": 0.7}],
             "synthesis": "Initial observation", "reasoning": "Starting work"}
            """);

        var topology = new DistributedTopologyBuilder()
                .chatModel(chatModel)
                .agentRoles(Map.of(
                        "agent-1", AgentRole.of("analysis", StructuralRole.PEER),
                        "agent-2", AgentRole.of("research", StructuralRole.PEER)))
                .convergenceThreshold(0.7)
                .buildTopology();

        var descriptor = topology.describeTopology(UUID.randomUUID());
        assertThat(descriptor.topologyType()).isEqualTo(TopologyType.DISTRIBUTED);
        assertThat(descriptor.agentRoles()).hasSize(2);
    }

    @Test
    void topologyRoutesSwarmEventsWithoutError() {
        var roles = Map.of(
                "a1", AgentRole.of("role-a", StructuralRole.PEER),
                "a2", AgentRole.of("role-b", StructuralRole.PEER));
        var topology = new DistributedTopologyBuilder()
                .chatModel(returning("{}"))
                .agentRoles(roles)
                .buildTopology();

        var ctx = new io.casehub.agency.orchestration.topology.TopologyContext(
                UUID.randomUUID(),
                new io.casehub.api.model.coordination.TopologyDescriptor(TopologyType.DISTRIBUTED, roles),
                returning("{}"),
                new io.casehub.agency.orchestration.loop.DecisionLoopFactory(
                        name -> c -> "", new io.casehub.agency.summarisation.EventStreamBus<>()),
                io.casehub.platform.agent.budget.AutonomyBudgetPolicy.defaults(),
                io.casehub.agency.orchestration.degradation.DegradationPolicy.defaults());
        var runtime = topology.configure(ctx);

        runtime.onSwarmEvent(new SwarmCoordinationEvent.ProvisioningChanged(UUID.randomUUID(), 2, 10));
        runtime.onSwarmEvent(new SwarmCoordinationEvent.ProgressUpdated(UUID.randomUUID(), 
                new SwarmProgress(0.5, 0.3, 0.4, Instant.now())));
        runtime.onSwarmEvent(new SwarmCoordinationEvent.MemberCompleted(UUID.randomUUID(), "a1", null));
    }

    @Test
    void writeBackHandlerAcceptsSignals() {
        var deposited = new java.util.ArrayList<String>();
        StigmergyWriteBackHandler.StigmergyWriter writer =
                (agentId, name, strength) -> deposited.add(name);

        var handler = new StigmergyWriteBackHandler(writer, "test-agent");

        var reasoner = new DistributedAgentReasoner(returning("""
            {"signals": [{"name": "in-progress:task-1", "strength": 1.0}],
             "reasoning": "Claiming task"}
            """), null);

        var result = reasoner.summarise(
                java.util.List.of(io.casehub.agency.orchestration.loop.ObservationEvent.of("tick", "")),
                null).toCompletableFuture().join();

        handler.accept(result);
        assertThat(deposited).containsExactly("in-progress:task-1");
    }

    @Test
    void reasonerFallsBackGracefullyOnError() {
        var reasoner = new DistributedAgentReasoner(failing(), null);

        var result = reasoner.summarise(
                java.util.List.of(io.casehub.agency.orchestration.loop.ObservationEvent.of("tick", "")),
                null).toCompletableFuture().join();

        assertThat(result).isInstanceOf(io.casehub.agency.orchestration.loop.DecisionOutcome.WriteBack.class);
        var wb = (io.casehub.agency.orchestration.loop.DecisionOutcome.WriteBack) result;
        assertThat(wb.signals()).isEmpty();
    }

    private static ChatModel returning(String response) {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(new AiMessage(response)).build());
        return model;
    }

    private static ChatModel failing() {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("LLM unavailable"));
        return model;
    }
}
