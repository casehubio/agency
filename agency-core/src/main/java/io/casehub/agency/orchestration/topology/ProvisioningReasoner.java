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
        var requestedCapabilities = extractRequestedCapabilities();
        var ctx = new ProvisioningContext(caseId, swarmState, requestedCapabilities, null);
        var advice = advisor.advise(ctx);
        return CompletableFuture.completedFuture(new DecisionOutcome.Provision(advice));
    }

    private Set<String> extractRequestedCapabilities() {
        if (swarmContext == null) { return Set.of(); }
        var roles = swarmContext.detectedRoles();
        if (roles == null || roles.isEmpty()) { return Set.of(); }
        var capabilities = new java.util.HashSet<String>();
        for (var role : roles) {
            capabilities.addAll(role.dominantFeatures());
        }
        return Set.copyOf(capabilities);
    }

    private SwarmBootstrapContext buildSwarmState() {
        var progress = swarmContext.swarmProgress();
        var signals = progress != null
                ? Map.of("consensus", progress.consensusScore(),
                         "stability", progress.stabilityScore())
                : Map.<String, Double>of();
        return new SwarmBootstrapContext(
                signals,
                Set.of(),
                swarmContext.detectedRoles(),
                swarmContext.detectedTeams(),
                progress,
                null,
                null);
    }
}
