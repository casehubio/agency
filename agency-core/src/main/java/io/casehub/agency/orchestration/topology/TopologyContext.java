package io.casehub.agency.orchestration.topology;

import io.casehub.eidos.api.RoleChangePolicy;
import io.casehub.platform.agent.budget.AutonomyBudgetPolicy;
import io.casehub.agency.orchestration.degradation.DegradationPolicy;
import io.casehub.agency.orchestration.loop.DecisionLoopEvent;
import io.casehub.agency.orchestration.loop.DecisionLoopFactory;
import io.casehub.api.model.coordination.TopologyDescriptor;
import dev.langchain4j.model.chat.ChatModel;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

public record TopologyContext(
        UUID caseId,
        TopologyDescriptor descriptor,
        ChatModel chatModel,
        DecisionLoopFactory loopFactory,
        AutonomyBudgetPolicy budgetPolicy,
        DegradationPolicy degradationPolicy,
        @Nullable RoleChangePolicy bridgingPolicy,
        @Nullable String groupId,
        @Nullable String tenancyId,
        @Nullable Consumer<DecisionLoopEvent> loopEventSink
) {
    public TopologyContext {
        Objects.requireNonNull(caseId, "caseId must not be null");
        Objects.requireNonNull(descriptor, "descriptor must not be null");
        Objects.requireNonNull(chatModel, "chatModel must not be null");
        Objects.requireNonNull(loopFactory, "loopFactory must not be null");
        Objects.requireNonNull(budgetPolicy, "budgetPolicy must not be null");
        Objects.requireNonNull(degradationPolicy, "degradationPolicy must not be null");
    }

    public TopologyContext(
            UUID caseId,
            TopologyDescriptor descriptor,
            ChatModel chatModel,
            DecisionLoopFactory loopFactory,
            AutonomyBudgetPolicy budgetPolicy,
            DegradationPolicy degradationPolicy) {
        this(caseId, descriptor, chatModel, loopFactory, budgetPolicy, degradationPolicy,
             null, null, null, null);
    }

    public Consumer<DecisionLoopEvent> loopEventSinkOrDefault() {
        return loopEventSink != null ? loopEventSink : e -> {};
    }
}
