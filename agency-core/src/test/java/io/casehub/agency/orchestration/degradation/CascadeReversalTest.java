package io.casehub.agency.orchestration.degradation;

import io.casehub.platform.agent.budget.BudgetPriority;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CascadeReversalTest {

    private DegradedEvent degraded(String capability, boolean fallbackActive) {
        return new DegradedEvent(capability, "reason", fallbackActive);
    }

    @Test
    void cascadeResetsWhenDegradedLoopsRecover() {
        var threshold = new SimpleFractionThreshold(0.5);
        var trigger = new CascadeDegradationTrigger();
        var priorities = Map.of(
            "agent-1", BudgetPriority.NORMAL,
            "agent-2", BudgetPriority.NORMAL,
            "agent-3", BudgetPriority.NORMAL,
            "agent-4", BudgetPriority.NORMAL);
        var handler = new CascadeHandler(threshold, priorities, List.of(trigger));

        handler.onDegradation(degraded("agent-1", true));
        handler.onDegradation(degraded("agent-2", true));
        assertThat(handler.isCascadeTriggered()).as("2/4 hits 50% threshold").isTrue();
        assertThat(trigger.shouldDegrade()).isTrue();

        handler.onDegradation(degraded("agent-1", false));
        assertThat(handler.isCascadeTriggered()).as("1/4 is below threshold — cascade should reset").isFalse();
        assertThat(trigger.shouldDegrade()).as("trigger should deactivate on recovery").isFalse();
    }

    @Test
    void cascadeCanRetriggerAfterRecovery() {
        var threshold = new SimpleFractionThreshold(0.5);
        var trigger = new CascadeDegradationTrigger();
        var priorities = Map.of("a", BudgetPriority.NORMAL, "b", BudgetPriority.NORMAL);
        var handler = new CascadeHandler(threshold, priorities, List.of(trigger));

        handler.onDegradation(degraded("a", true));
        assertThat(handler.isCascadeTriggered()).isTrue();

        handler.onDegradation(degraded("a", false));
        assertThat(handler.isCascadeTriggered()).isFalse();

        handler.onDegradation(degraded("b", true));
        assertThat(handler.isCascadeTriggered()).as("should re-trigger after full recovery cycle").isTrue();
        assertThat(trigger.shouldDegrade()).isTrue();
    }
}
