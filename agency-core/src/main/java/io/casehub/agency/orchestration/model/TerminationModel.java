package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;
import java.time.Duration;
import java.util.List;
import java.util.Set;

public sealed interface TerminationModel {
    record MaxIterations(int max) implements TerminationModel {}
    record GoalReached(String predicate) implements TerminationModel {}
    record JudgeConvergence(@Nullable AgentModel judge, int maxIterations) implements TerminationModel {}
    record Convergence(double threshold) implements TerminationModel {}
    record Deadline(Duration timeout) implements TerminationModel {}
    record Composite(List<TerminationModel> conditions) implements TerminationModel {
        public Composite { conditions = List.copyOf(conditions); }
    }
    record AllAgreed(@Nullable Set<String> resolvedStatuses) implements TerminationModel {}
    record Supervisor(String role, @Nullable String signalType) implements TerminationModel {}
    record Contested(int maxDisputeRounds) implements TerminationModel {}
    record Accepted() implements TerminationModel {}
    record TerminalOutcome() implements TerminationModel {}
}
