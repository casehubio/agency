package io.casehub.agency.spring.integration;

import io.casehub.agency.communication.channel.summary.HeuristicMessageSummariser;
import io.casehub.agency.communication.channel.summary.NoOpThreadSummaryStore;
import io.casehub.agency.deliberation.conversation.protocol.ConversationProtocol;
import io.casehub.agency.deliberation.judgment.protocol.JudgmentProtocol;
import io.casehub.agency.deliberation.negotiation.protocol.NegotiationProtocol;
import io.casehub.agency.governance.attestation.AttestationIntentWriter;
import io.casehub.agency.governance.attestation.NoOpAttestationIntentWriter;
import io.casehub.agency.governance.routing.agent.CbrAgentRoutingStrategy;
import io.casehub.agency.governance.routing.agent.CbrRoutingPromptSection;
import io.casehub.agency.governance.routing.agent.CoordinationSignalProvider;
import io.casehub.agency.governance.routing.agent.DispositionAwareRouting;
import io.casehub.agency.governance.routing.agent.LlmAgentRoutingStrategy;
import io.casehub.agency.governance.routing.agent.PlanCompositionAnalyser;
import io.casehub.agency.governance.routing.agent.PredecessorAnalyser;
import io.casehub.agency.perception.narrative.DecisionNarrativePipeline;
import io.casehub.agency.social.cognition.CognitionAvatarAdapter;
import io.casehub.neocortex.cognition.drive.DriveOrchestrator;
import io.casehub.neocortex.cognition.emergence.SocialNormDetector;
import io.casehub.neocortex.cognition.goal.GoalProposalOrchestrator;
import io.casehub.neocortex.cognition.innerlife.InnerLifeOrchestrator;
import io.casehub.neocortex.cognition.mentalmodel.MentalModelOrchestrator;
import io.casehub.neocortex.cognition.mood.MoodOrchestrator;
import io.casehub.neocortex.cognition.narrative.NarrativeOrchestrator;
import io.casehub.neocortex.cognition.strategy.StrategyLearningOrchestrator;
import io.casehub.neocortex.cognition.usermodel.UserModelOrchestrator;
import io.casehub.qhorus.api.store.ThreadSummaryStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestMockConfiguration.class)
class SpringBootCompositionTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
    }

    @Test
    void autoConfigurationBeansPresent() {
        assertThat(context.getBean(MoodOrchestrator.class)).isNotNull();
        assertThat(context.getBean(DriveOrchestrator.class)).isNotNull();
        assertThat(context.getBean(CognitionAvatarAdapter.class)).isNotNull();
        assertThat(context.getBean(NarrativeOrchestrator.class)).isNotNull();
        assertThat(context.getBean(MentalModelOrchestrator.class)).isNotNull();
        assertThat(context.getBean(UserModelOrchestrator.class)).isNotNull();
        assertThat(context.getBean(StrategyLearningOrchestrator.class)).isNotNull();
        assertThat(context.getBean(InnerLifeOrchestrator.class)).isNotNull();
        assertThat(context.getBean(GoalProposalOrchestrator.class)).isNotNull();
        assertThat(context.getBean(SocialNormDetector.class)).isNotNull();
        assertThat(context.getBean(DecisionNarrativePipeline.class)).isNotNull();
    }

    @Test
    void defaultBeansFallbackWhenNoConsumerOverride() {
        assertThat(context.getBean(AttestationIntentWriter.class))
                .isInstanceOf(NoOpAttestationIntentWriter.class);
        assertThat(context.getBean(ThreadSummaryStore.class))
                .isInstanceOf(NoOpThreadSummaryStore.class);
        assertThat(context.getBean(HeuristicMessageSummariser.class)).isNotNull();
    }

    @Test
    void routingBeansPresent() {
        assertThat(context.getBean(LlmAgentRoutingStrategy.class)).isNotNull();
        assertThat(context.getBean(CbrAgentRoutingStrategy.class)).isNotNull();
        assertThat(context.getBean(CbrRoutingPromptSection.class)).isNotNull();
        assertThat(context.getBean(DispositionAwareRouting.class)).isNotNull();
        assertThat(context.getBean(CoordinationSignalProvider.class)).isNotNull();
        assertThat(context.getBean(PlanCompositionAnalyser.class)).isNotNull();
        assertThat(context.getBean(PredecessorAnalyser.class)).isNotNull();
    }

    @Test
    void protocolBeansPresent() {
        assertThat(context.getBean(JudgmentProtocol.class)).isNotNull();
        assertThat(context.getBean(NegotiationProtocol.class)).isNotNull();
        assertThat(context.getBean(ConversationProtocol.class)).isNotNull();
    }
}
