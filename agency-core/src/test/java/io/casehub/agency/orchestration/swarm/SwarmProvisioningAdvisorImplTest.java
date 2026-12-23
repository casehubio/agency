package io.casehub.agency.orchestration.swarm;

import io.casehub.api.model.stigmergy.IntegrationPolicy;
import io.casehub.api.model.stigmergy.SwarmBootstrapContext;
import io.casehub.api.spi.stigmergy.SwarmProvisioningAdvisor.ProvisioningContext;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SwarmProvisioningAdvisorImplTest {

    private ChatModel chatModel;
    private SwarmContext  context;

    @BeforeEach
    void setUp() {
        chatModel = mock(ChatModel.class);
        context       = new SwarmContext();
    }

    @Test
    void advise_delegatesToLlm() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(new AiMessage("""
                                                {"shouldProvision": true, "reasoning": "Need more analysts"}
                                                """)).build());

        var advisor = new SwarmProvisioningAdvisorImpl(chatModel, context);
        var advice  = advisor.advise(provisioningContext());
        assertThat(advice.shouldProvision()).isTrue();
        assertThat(advice.reasoning()).contains("analysts");
    }

    @Test
    void advise_fallsBackOnLlmFailure() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("LLM unavailable"));

        var advisor = new SwarmProvisioningAdvisorImpl(chatModel, context);
        var advice  = advisor.advise(provisioningContext());
        assertThat(advice).isNotNull();
        assertThat(advice.reasoning()).contains("heuristic");
    }

    @Test
    void advise_fallsBackWhenBudgetExhausted() {
        var pool = new io.casehub.platform.agent.budget.AutonomyBudgetPool(
                new io.casehub.platform.agent.budget.AutonomyBudgetPolicy(1, 500_000, 0.0, 1, 500_000), "test");
        pool.tryAcquire(io.casehub.platform.agent.budget.BudgetPriority.RESERVED);

        var advisor = new SwarmProvisioningAdvisorImpl(chatModel, context);
        advisor.setBudgetPool(pool);

        var advice = advisor.advise(provisioningContext());
        assertThat(advice).isNotNull();
        assertThat(advice.reasoning()).contains("heuristic");
        org.mockito.Mockito.verifyNoInteractions(chatModel);
    }


    private ProvisioningContext provisioningContext() {
        return new ProvisioningContext(
                UUID.randomUUID(),
                mock(SwarmBootstrapContext.class),
                Set.of("analysis"),
                mock(IntegrationPolicy.class));
    }
}
