package io.casehub.agency.spring.integration;

import io.casehub.api.spi.routing.RoutingPromptAssembler;
import io.casehub.neocortex.cognition.drive.DriveConfig;
import io.casehub.neocortex.cognition.emergence.NormDetectionConfig;
import io.casehub.neocortex.cognition.goal.GoalEscalationConfig;
import io.casehub.neocortex.cognition.goal.GoalProposalConfig;
import io.casehub.neocortex.cognition.innerlife.InnerLifeConfig;
import io.casehub.neocortex.cognition.mentalmodel.MentalModelConfig;
import io.casehub.neocortex.cognition.mood.MoodConfig;
import io.casehub.neocortex.cognition.narrative.NarrativeConfig;
import io.casehub.neocortex.cognition.strategy.StrategyLearningConfig;
import io.casehub.neocortex.cognition.usermodel.UserModelConfig;
import io.casehub.neocortex.memory.cbr.CbrRecordStore;
import io.casehub.neocortex.memory.reflection.ReflectionOrchestrator;
import io.casehub.platform.agent.AgentProvider;
import io.casehub.qhorus.api.channel.ChannelProjector;
import io.casehub.qhorus.api.store.CrossTenantMessageStore;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.util.List;

import static org.mockito.Mockito.mock;

@TestConfiguration
class TestMockConfiguration {

    // ── Config records with real defaults ──

    @Bean
    MoodConfig moodConfig() {
        return MoodConfig.defaults();
    }

    @Bean
    DriveConfig driveConfig() {
        return DriveConfig.defaults();
    }

    @Bean
    UserModelConfig userModelConfig() {
        return UserModelConfig.defaults();
    }

    @Bean
    MentalModelConfig mentalModelConfig() {
        return MentalModelConfig.defaults();
    }

    @Bean
    StrategyLearningConfig strategyLearningConfig() {
        return StrategyLearningConfig.defaults();
    }

    @Bean
    NarrativeConfig narrativeConfig() {
        return NarrativeConfig.defaults();
    }

    @Bean
    InnerLifeConfig innerLifeConfig() {
        return InnerLifeConfig.defaults();
    }

    @Bean
    NormDetectionConfig normDetectionConfig() {
        return NormDetectionConfig.defaults();
    }

    @Bean
    GoalProposalConfig goalProposalConfig() {
        return GoalProposalConfig.defaults();
    }

    @Bean
    GoalEscalationConfig goalEscalationConfig() {
        return GoalEscalationConfig.defaults();
    }

    // ── Mocked SPIs ──

    @Bean
    CbrRecordStore cbrRecordStore() {
        return mock(CbrRecordStore.class);
    }

    @Bean
    ReflectionOrchestrator reflectionOrchestrator() {
        return mock(ReflectionOrchestrator.class);
    }

    @Bean
    AgentProvider agentProvider() {
        return mock(AgentProvider.class);
    }

    @Bean
    dev.langchain4j.model.chat.ChatModel chatModel() {
        return mock(dev.langchain4j.model.chat.ChatModel.class);
    }

    @Bean
    CrossTenantMessageStore crossTenantMessageStore() {
        return mock(CrossTenantMessageStore.class);
    }

    @Bean
    ChannelProjector channelProjector() {
        return mock(ChannelProjector.class);
    }

    @Bean
    RoutingPromptAssembler routingPromptAssembler() {
        return new RoutingPromptAssembler(List.of());
    }
}
