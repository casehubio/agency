package io.casehub.agency.orchestration.multiswarm;

import io.casehub.agency.deliberation.belief.Belief;
import io.casehub.agency.deliberation.belief.BeliefSet;
import io.casehub.api.model.coordination.SwarmDescriptor;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class LlmConflictMediatorTest {

    UUID swarmA = UUID.randomUUID();
    UUID swarmB = UUID.randomUUID();
    UUID caseId = UUID.randomUUID();

    ConflictContext conflictContext() {
        var finding = new MultiSwarmSignal.Finding(swarmA, Set.of("analysis"),
                System.currentTimeMillis(), "domain", "node-7:healthy", 0.9, Map.of());
        var notification = new CrossSwarmNotification(swarmA, swarmB,
                NotificationType.CONFLICT, finding, 0.8);
        var beliefs = new BeliefSet<SwarmConclusion>()
                .expand(Belief.of("a:domain",
                        new SwarmConclusion(swarmA, "domain", "node-7:healthy", 0.9), 90));
        var contracted = List.of(
                Belief.of("b:domain",
                        new SwarmConclusion(swarmB, "domain", "node-7:degraded", 0.8), 80));
        return new ConflictContext(notification, beliefs, contracted,
                Map.of(swarmA, new SwarmProgress(0.9, 0.8, 0.9, Instant.now())),
                Map.of(),
                Map.of(swarmA, new SwarmDescriptor(swarmA, caseId, TopologyType.CENTRALISED,
                                Set.of("analysis"), Set.of("agent-1"), null),
                        swarmB, new SwarmDescriptor(swarmB, caseId, TopologyType.CENTRALISED,
                                Set.of("remediation"), Set.of("agent-2"), null)));
    }

    static ChatModel returning(String response) {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(new AiMessage(response)).build());
        return model;
    }

    static ChatModel capturingAndReturning(AtomicReference<ChatRequest> captured, String response) {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(any(ChatRequest.class))).thenAnswer(inv -> {
            captured.set(inv.getArgument(0));
            return ChatResponse.builder().aiMessage(new AiMessage(response)).build();
        });
        return model;
    }

    static ChatModel failing() {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("connection refused"));
        return model;
    }

    @Test
    void resolves_conflict_from_valid_json() {
        var mediator = new LlmConflictMediator(returning("""
                {"resolution": "node-7:healthy", "updatedConclusion": "node-7:healthy",
                 "confidence": 0.95, "justification": "Higher confidence from analysis swarm"}
                """));

        var result = mediator.mediate(conflictContext());

        assertThat(result).isInstanceOf(MediationResult.Resolved.class);
        var resolved = (MediationResult.Resolved) result;
        assertThat(resolved.resolution()).contains("node-7:healthy");
        assertThat(resolved.updatedBelief()).isNotNull();
        assertThat(resolved.updatedBelief().value().confidence()).isEqualTo(0.95);
    }

    @Test
    void includes_conflict_type_in_system_prompt() {
        var captured = new AtomicReference<ChatRequest>();
        var mediator = new LlmConflictMediator(capturingAndReturning(captured, """
                {"resolution": "resolved", "updatedConclusion": "node-7:healthy",
                 "confidence": 0.9, "justification": "test"}
                """));

        mediator.mediate(conflictContext());

        var sysMsg = captured.get().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage)
                .map(m -> ((dev.langchain4j.data.message.SystemMessage) m).text())
                .findFirst().orElseThrow();
        assertThat(sysMsg).contains("contradicting conclusions");
    }

    @Test
    void user_prompt_includes_belief_context() {
        var captured = new AtomicReference<ChatRequest>();
        var mediator = new LlmConflictMediator(capturingAndReturning(captured, """
                {"resolution": "resolved", "updatedConclusion": "node-7:healthy",
                 "confidence": 0.9, "justification": "test"}
                """));

        mediator.mediate(conflictContext());

        var userMsg = captured.get().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.UserMessage)
                .map(m -> ((dev.langchain4j.data.message.UserMessage) m).singleText())
                .findFirst().orElseThrow();
        assertThat(userMsg).contains("node-7:healthy");
        assertThat(userMsg).contains("node-7:degraded");
        assertThat(userMsg).contains("Beliefs Removed by AGM Revision");
    }

    @Test
    void clamps_out_of_range_confidence_above_one() {
        var mediator = new LlmConflictMediator(returning("""
                                                         {"resolution": "node-7:healthy", "updatedConclusion": "node-7:healthy",
                                                          "confidence": 1.5, "justification": "over-confident"}
                                                         """));

        var result = mediator.mediate(conflictContext());

        assertThat(result).isInstanceOf(MediationResult.Resolved.class);
        var resolved = (MediationResult.Resolved) result;
        assertThat(resolved.updatedBelief().value().confidence()).isLessThanOrEqualTo(1.0);
    }

    @Test
    void clamps_negative_confidence() {
        var mediator = new LlmConflictMediator(returning("""
                                                         {"resolution": "node-7:healthy", "updatedConclusion": "node-7:healthy",
                                                          "confidence": -0.3, "justification": "negative"}
                                                         """));

        var result = mediator.mediate(conflictContext());

        assertThat(result).isInstanceOf(MediationResult.Resolved.class);
        var resolved = (MediationResult.Resolved) result;
        assertThat(resolved.updatedBelief().value().confidence()).isGreaterThanOrEqualTo(0.0);
    }

    @Test
    void returns_fallback_on_agent_error_instead_of_throwing() {
        var mediator = new LlmConflictMediator(failing());

        var result = mediator.mediate(conflictContext());

        assertThat(result).isInstanceOf(MediationResult.FallbackApplied.class);
        var applied = (MediationResult.FallbackApplied) result;
        assertThat(applied.fallbackAction()).isEqualTo("llm_agent_error");
    }


    @Test
    void falls_back_on_unparseable_response() {
        var mediator = new LlmConflictMediator(returning("I cannot help with that"));

        var result = mediator.mediate(conflictContext());

        assertThat(result).isInstanceOf(MediationResult.FallbackApplied.class);
        var applied = (MediationResult.FallbackApplied) result;
        assertThat(applied.fallbackAction()).isEqualTo("llm_parse_error");
    }
}
