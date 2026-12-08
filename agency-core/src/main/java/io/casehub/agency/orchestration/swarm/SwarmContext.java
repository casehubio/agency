package io.casehub.agency.orchestration.swarm;

import io.casehub.api.model.stigmergy.DetectedRole;
import io.casehub.api.model.stigmergy.DetectedTeam;
import io.casehub.api.model.stigmergy.SwarmProgress;
import io.casehub.api.spi.routing.RetrievedExperience;
import org.jspecify.annotations.Nullable;

import java.util.List;

public class SwarmContext {

    private final Object lock = new Object();

    private List<DetectedRole> detectedRoles = List.of();
    private List<DetectedTeam> detectedTeams = List.of();
    private @Nullable SwarmProgress swarmProgress;
    private @Nullable String activeStrategy;
    private List<RetrievedExperience> experiences = List.of();
    private int currentSize;
    private int maxSize;
    private String variantSlot;

    private final java.util.concurrent.CopyOnWriteArrayList<String> completedMembers = new java.util.concurrent.CopyOnWriteArrayList<>();

    public void onSwarmInitialised(List<RetrievedExperience> experiences, SwarmProgress progress) {
        synchronized (lock) {
            this.swarmProgress = progress;
            this.experiences = List.copyOf(experiences);
        }
    }

    public void onRoleChanged(List<DetectedRole> roles, SwarmProgress progress) {
        synchronized (lock) {
            this.detectedRoles = List.copyOf(roles);
            this.swarmProgress = progress;
        }
    }

    public void onTeamChanged(List<DetectedTeam> teams, SwarmProgress progress) {
        synchronized (lock) {
            this.detectedTeams = List.copyOf(teams);
            this.swarmProgress = progress;
        }
    }

    public void onProgressUpdated(SwarmProgress progress) {
        synchronized (lock) {
            this.swarmProgress = progress;
        }
    }

    public void onProvisioningChanged(int currentSize, int maxSize) {
        synchronized (lock) {
            this.currentSize = currentSize;
            this.maxSize = maxSize;
        }
    }

    public void onMemberCompleted(String agentId) {
        completedMembers.addIfAbsent(agentId);
    }

    public void setActiveStrategy(String strategy) {
        synchronized (lock) {
            this.activeStrategy = strategy;
        }
    }

    public List<DetectedRole> detectedRoles()      { synchronized (lock) { return detectedRoles; } }
    public List<DetectedTeam> detectedTeams()      { synchronized (lock) { return detectedTeams; } }
    public @Nullable SwarmProgress swarmProgress() { synchronized (lock) { return swarmProgress; } }
    public @Nullable String activeStrategy()       { synchronized (lock) { return activeStrategy; } }
    public List<RetrievedExperience> experiences()  { synchronized (lock) { return experiences; } }
    public int currentSize()                       { synchronized (lock) { return currentSize; } }
    public int maxSize()                           { synchronized (lock) { return maxSize; } }
    public List<String> completedMembers()         { return List.copyOf(completedMembers); }
    public String variantSlot()                    { synchronized (lock) { return variantSlot; } }
    public void setVariantSlot(String variantSlot) { synchronized (lock) { this.variantSlot = variantSlot; } }
}
