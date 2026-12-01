package io.casehub.agency.orchestration.topology;

import io.casehub.agency.orchestration.loop.DecisionOutcome;
import io.casehub.agency.orchestration.loop.ObservationEvent;
import io.casehub.agency.orchestration.swarm.SwarmContext;
import io.casehub.agency.summarisation.ContentSummariser;
import io.casehub.api.model.stigmergy.SwarmBootstrapContext;
import io.casehub.api.spi.stigmergy.SwarmProvisioningAdvisor;
import io.casehub.api.spi.stigmergy.SwarmProvisioningAdvisor.ProvisioningContext;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

class ProvisioningReasoner implements ContentSummariser<ObservationEvent, DecisionOutcome> {

    private final SwarmProvisioningAdvisor advisor;
    private final UUID caseId;
    private final @Nullable SwarmContext swarmContext;

    ProvisioningReasoner(SwarmProvisioningAdvisor advisor, UUID caseId) {
        this(advisor, caseId, null);
    }

    ProvisioningReasoner(SwarmProvisioningAdvisor advisor, UUID caseId,
                         @Nullable SwarmContext swarmContext) {
        this.advisor = advisor;
        this.caseId = caseId;
        this.swarmContext = swarmContext;
    }

    @Override
    public CompletionStage<DecisionOutcome> summarise(
            List<ObservationEvent> items, @Nullable DecisionOutcome previous) {
        var swarmState = swarmContext != null ? buildSwarmState() : null;
        var ctx = new ProvisioningContext(caseId, swarmState, Set.of(), null);
        var advice = advisor.advise(ctx);
        return CompletableFuture.completedFuture(new DecisionOutcome.Provision(advice));
    }

    private SwarmBootstrapContext buildSwarmState() {
        return new SwarmBootstrapContext(
                Map.of(),
                Set.of(),
                swarmContext.detectedRoles(),
                swarmContext.detectedTeams(),
                swarmContext.swarmProgress(),
                null,
                null);
    }
}
