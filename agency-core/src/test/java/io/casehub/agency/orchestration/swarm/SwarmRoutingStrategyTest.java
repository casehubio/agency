package io.casehub.agency.orchestration.swarm;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.routing.RoutingContext;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SwarmRoutingStrategyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ChatModel chatModel;
    private SwarmExperienceSection experienceSection;

    @BeforeEach
    void setUp() {
        chatModel = mock(ChatModel.class);
        experienceSection = new SwarmExperienceSection(ExperienceReplayConfig.defaults());
    }

    @Test
    void route_returnsSwarmAssignmentOnSuccess() {
        mockLlmResponse("""
                {"agents": ["analyst", "responder"], "teams": {"analysis": ["analyst"]}, "strategy": "divide"}
                """);

        var strategy = new SwarmRoutingStrategy(chatModel, experienceSection, 12);
        var context = routingContext(List.of(
                candidate("analyst"), candidate("responder")));
        var decision = strategy.route(context);

        assertThat(decision).isInstanceOf(RoutingDecision.SwarmAssignment.class);
        var assignment = (RoutingDecision.SwarmAssignment) decision;
        assertThat(assignment.agents()).hasSize(2);
        assertThat(assignment.strategy()).isEqualTo("divide");
        assertThat(assignment.teams()).containsKey("analysis");
    }

    @Test
    void route_fallsBackWhenLlmFails() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("LLM unavailable"));

        var strategy = new SwarmRoutingStrategy(chatModel, experienceSection, 12);
        var context = routingContext(List.of(candidate("analyst")));
        var decision = strategy.route(context);

        assertThat(decision).isInstanceOf(RoutingDecision.SwarmAssignment.class);
        var assignment = (RoutingDecision.SwarmAssignment) decision;
        assertThat(assignment.strategy()).isEqualTo("heuristic-all");
    }

    @Test
    void route_fallsBackWhenBudgetExhausted() {
        var pool = new io.casehub.platform.agent.budget.AutonomyBudgetPool(
                new io.casehub.platform.agent.budget.AutonomyBudgetPolicy(1, 500_000, 0.0, 1, 500_000), "test");
        pool.tryAcquire(io.casehub.platform.agent.budget.BudgetPriority.RESERVED);

        var strategy = new SwarmRoutingStrategy(chatModel, experienceSection, 12);
        strategy.setBudgetPool(pool);

        var context  = routingContext(List.of(candidate("analyst"), candidate("responder")));
        var decision = strategy.route(context);

        assertThat(decision).isInstanceOf(RoutingDecision.SwarmAssignment.class);
        var assignment = (RoutingDecision.SwarmAssignment) decision;
        assertThat(assignment.strategy()).isEqualTo("heuristic-all");
        assertThat(assignment.agents()).hasSize(2);
        org.mockito.Mockito.verifyNoInteractions(chatModel);
    }


    @Test
    void route_unresolvableWhenNoCandidates() {
        var strategy = new SwarmRoutingStrategy(chatModel, experienceSection, 12);
        var context = routingContext(List.of());
        var decision = strategy.route(context);

        assertThat(decision).isInstanceOf(RoutingDecision.Unresolvable.class);
    }

    @Test
    void route_preFiltersLargeCandidateSet() {
        var candidates = IntStream.rangeClosed(1, 15)
                .mapToObj(i -> candidate("agent-" + i))
                .collect(Collectors.toList());

        mockLlmResponse("""
                {"agents": ["agent-1", "agent-2"], "teams": {}, "strategy": "filtered"}
                """);

        var strategy = new SwarmRoutingStrategy(chatModel, experienceSection, 5);
        var context = routingContext(candidates);
        var decision = strategy.route(context);

        assertThat(decision).isInstanceOf(RoutingDecision.SwarmAssignment.class);
    }

    @Test
    void route_appliesSystemPromptCustomiser() {
        var customiser = mock(io.casehub.agency.optimisation.prompt.SystemPromptCustomiser.class);
        when(customiser.customise(any(), eq(io.casehub.agency.orchestration.swarm.prompt.SwarmPromptSignatures.TEAM_FORMATION.id()), eq("control")))
                .thenAnswer(inv -> inv.getArgument(0) + "\n## Optimised Instructions\nUse diversity.");

        var strategy = new SwarmRoutingStrategy(chatModel, experienceSection, 12, customiser, List.<SwarmPromptSection>of());
        strategy.setVariantSlot("control");

        mockLlmResponse("""
                        {"agents": ["analyst"], "teams": {"t1": ["analyst"]}, "strategy": "solo"}
                        """);

        var captor = org.mockito.ArgumentCaptor.forClass(ChatRequest.class);
        var context      = routingContext(List.of(candidate("analyst")));
        strategy.route(context);

        org.mockito.Mockito.verify(chatModel).chat(captor.capture());
        var sysText = captor.getValue().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage)
                .map(m -> ((dev.langchain4j.data.message.SystemMessage) m).text())
                .findFirst().orElse("");
        assertThat(sysText).contains("Optimised Instructions");
    }

    @Test
    void route_includesAdditionalSections() {
        SwarmPromptSection section  = ctx -> "## Few-Shot Examples\n1. Previous team: [a, b]";
        var                strategy = new SwarmRoutingStrategy(chatModel, experienceSection, 12, null, List.of(section));

        mockLlmResponse("""
                        {"agents": ["analyst"], "teams": {"t1": ["analyst"]}, "strategy": "solo"}
                        """);

        var captor = org.mockito.ArgumentCaptor.forClass(ChatRequest.class);
        var context      = routingContext(List.of(candidate("analyst")));
        strategy.route(context);

        org.mockito.Mockito.verify(chatModel).chat(captor.capture());
        var sysText = captor.getValue().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.SystemMessage)
                .map(m -> ((dev.langchain4j.data.message.SystemMessage) m).text())
                .findFirst().orElse("");
        assertThat(sysText).contains("Few-Shot Examples");
    }


    private void mockLlmResponse(String json) {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage(json)).build());
    }

    private RoutingCandidate candidate(String name) {
        var ref = AgentRef.external(name, x ->
                java.util.concurrent.CompletableFuture.completedFuture(
                        io.casehub.agency.core.AgentResult.success(null, "ok")));
        return new RoutingCandidate(ref, null);
    }

    private RoutingContext<SwarmContext> routingContext(List<RoutingCandidate> candidates) {
        return new RoutingContext<>("swarm-task", candidates, new SwarmContext());
    }
}
