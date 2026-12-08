package io.casehub.agency.orchestration.swarm;

import io.casehub.api.model.coordination.SwarmCoordinationEvent;
import io.casehub.api.model.stigmergy.DetectedRole;
import io.casehub.api.model.stigmergy.DetectedTeam;
import io.casehub.api.model.stigmergy.SwarmProgress;
import io.casehub.api.spi.stigmergy.SwarmCoordinationListener;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
public class SwarmCoordinationListenerBridge implements SwarmCoordinationListener {

    private static final Logger LOG = Logger.getLogger(SwarmCoordinationListenerBridge.class.getName());

    private final ConcurrentHashMap<UUID, SwarmEventSource> sources = new ConcurrentHashMap<>();

    public void bind(UUID caseId, SwarmEventSource eventSource) {
        sources.put(caseId, eventSource);
    }

    @Deprecated(forRemoval = true)
    public void bind(SwarmEventSource eventSource) {
        bind(new UUID(0, 0), eventSource);
    }

    public void unbind(UUID caseId) {
        sources.remove(caseId);
    }

    public boolean isBound() {
        return !sources.isEmpty();
    }

    public boolean isBound(UUID caseId) {
        return sources.containsKey(caseId);
    }

    @Override
    public void onSwarmInitialised(UUID caseId, SwarmProgress progress) {
        var source = sources.get(caseId);
        if (source == null) return;
        try {
            source.onSwarmEvent(new SwarmCoordinationEvent.SwarmInitialised(caseId, List.of(), progress));
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to bridge SwarmInitialised event", e);
        }
    }

    @Override
    public void onRoleChanged(UUID caseId, List<DetectedRole> roles, SwarmProgress progress) {
        var source = sources.get(caseId);
        if (source == null) return;
        try {
            source.onSwarmEvent(new SwarmCoordinationEvent.RoleChanged(caseId, roles, progress));
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to bridge RoleChanged event", e);
        }
    }

    @Override
    public void onTeamChanged(UUID caseId, List<DetectedTeam> teams, SwarmProgress progress) {
        var source = sources.get(caseId);
        if (source == null) return;
        try {
            source.onSwarmEvent(new SwarmCoordinationEvent.TeamChanged(caseId, teams, progress));
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to bridge TeamChanged event", e);
        }
    }

    @Override
    public void onProgressUpdated(UUID caseId, SwarmProgress progress) {
        var source = sources.get(caseId);
        if (source == null) return;
        try {
            source.onSwarmEvent(new SwarmCoordinationEvent.ProgressUpdated(caseId, progress));
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to bridge ProgressUpdated event", e);
        }
    }

    @Override
    public void onMemberCompleted(UUID caseId, String agentId) {
        var source = sources.get(caseId);
        if (source == null) return;
        try {
            source.onSwarmEvent(new SwarmCoordinationEvent.MemberCompleted(caseId, agentId, null));
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to bridge MemberCompleted event", e);
        }
    }

    @Override
    public void onProvisioningChanged(UUID caseId, int currentSize, int maxSize) {
        var source = sources.get(caseId);
        if (source == null) return;
        try {
            source.onSwarmEvent(new SwarmCoordinationEvent.ProvisioningChanged(caseId, currentSize, maxSize));
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to bridge ProvisioningChanged event", e);
        }
    }
}
