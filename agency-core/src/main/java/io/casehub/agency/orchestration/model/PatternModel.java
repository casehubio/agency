package io.casehub.agency.orchestration.model;

import io.casehub.agency.orchestration.execution.PatternType;
import org.jspecify.annotations.Nullable;
import java.util.List;

public sealed interface PatternModel {
    PatternType patternType();
    SharedPatternConfig config();

    record Supervisor(SharedPatternConfig config) implements PatternModel {
        @Override public PatternType patternType() { return PatternType.SUPERVISOR; }
    }

    record Debate(SharedPatternConfig config, int maxRounds,
                  @Nullable AgentModel judge) implements PatternModel {
        @Override public PatternType patternType() { return PatternType.DEBATE; }
    }

    record Loop(SharedPatternConfig config, int maxIterations,
                @Nullable TerminationModel exitCondition) implements PatternModel {
        @Override public PatternType patternType() { return PatternType.LOOP; }
    }

    record Parallel(SharedPatternConfig config) implements PatternModel {
        @Override public PatternType patternType() { return PatternType.PARALLEL; }
    }

    record Voting(SharedPatternConfig config) implements PatternModel {
        @Override public PatternType patternType() { return PatternType.VOTING; }
    }

    record Conditional(SharedPatternConfig config,
                       List<BranchModel> branches,
                       @Nullable AgentModel defaultAgent) implements PatternModel {
        public Conditional { branches = List.copyOf(branches); }
        @Override public PatternType patternType() { return PatternType.CONDITIONAL; }
    }

    record Sequence(SharedPatternConfig config) implements PatternModel {
        @Override public PatternType patternType() { return PatternType.SEQUENCE; }
    }

    record Htn(SharedPatternConfig config,
               @Nullable TaskNodeModel rootTask) implements PatternModel {
        @Override public PatternType patternType() { return PatternType.HTN; }
    }

    record Swarm(SharedPatternConfig config,
                 @Nullable SwarmConfigModel swarmConfig) implements PatternModel {
        @Override public PatternType patternType() { return PatternType.SWARM; }
    }
}
