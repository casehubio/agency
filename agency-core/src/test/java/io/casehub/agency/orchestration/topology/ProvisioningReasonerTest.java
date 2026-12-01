package io.casehub.agency.orchestration.topology;

import io.casehub.agency.orchestration.loop.DecisionOutcome;
import io.casehub.agency.orchestration.loop.ObservationEvent;
import io.casehub.agency.orchestration.swarm.SwarmContext;
import io.casehub.api.spi.stigmergy.SwarmProvisioningAdvisor;
import io.casehub.api.spi.stigmergy.SwarmProvisioningAdvisor.ProvisioningAdvice;
import io.casehub.api.spi.stigmergy.SwarmProvisioningAdvisor.ProvisioningContext;
import io.casehub.api.model.stigmergy.SwarmProgress;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ProvisioningReasonerTest {

    @Test
    void summarise_delegatesToAdvisor() throws Exception {
        var advice = new ProvisioningAdvice(true, null, null, "scale needed");
        SwarmProvisioningAdvisor advisor = ctx -> advice;

        var reasoner = new ProvisioningReasoner(advisor, UUID.randomUUID());
        var event = ObservationEvent.of("provisioning-changed", "trigger");
        var result = reasoner.summarise(List.of(event), null)
                .toCompletableFuture().get();

        assertThat(result).isInstanceOf(DecisionOutcome.Provision.class);
        assertThat(((DecisionOutcome.Provision) result).advice()).isEqualTo(advice);
    }

    @Test
    void summarise_passesSwarmStateToAdvisor() throws Exception {
        var capturedCtx = new AtomicReference<ProvisioningContext>();
        var advice = new ProvisioningAdvice(true, null, null, "scale needed");
        SwarmProvisioningAdvisor advisor = ctx -> {
            capturedCtx.set(ctx);
            return advice;
        };

        var swarmContext = new SwarmContext();
        var progress = new SwarmProgress(0.8, 0.6, 0.9, Instant.now());
        swarmContext.onProgressUpdated(progress);

        var reasoner = new ProvisioningReasoner(advisor, UUID.randomUUID(), swarmContext);
        var event = ObservationEvent.of("provisioning-changed", "trigger");
        reasoner.summarise(List.of(event), null).toCompletableFuture().get();

        assertThat(capturedCtx.get()).isNotNull();
        assertThat(capturedCtx.get().swarmState()).isNotNull();
        assertThat(capturedCtx.get().swarmState().swarmProgress()).isEqualTo(progress);
    }

    @Test
    void summarise_noProvision_returnsFalseAdvice() throws Exception {
        var advice = new ProvisioningAdvice(false, null, null, "stable");
        SwarmProvisioningAdvisor advisor = ctx -> advice;

        var reasoner = new ProvisioningReasoner(advisor, UUID.randomUUID());
        var result = reasoner.summarise(
                List.of(ObservationEvent.of("tick", "poll")), null)
                .toCompletableFuture().get();

        assertThat(((DecisionOutcome.Provision) result).advice().shouldProvision()).isFalse();
    }
}
