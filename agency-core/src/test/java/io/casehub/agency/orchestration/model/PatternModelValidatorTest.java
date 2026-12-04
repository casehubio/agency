package io.casehub.agency.orchestration.model;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import static org.assertj.core.api.Assertions.assertThat;

class PatternModelValidatorTest {

    private final PatternModelValidator validator = new PatternModelValidator();

    @Test
    void rejectsConditionalWithoutBranches() {
        var config = config(List.of(AgentModel.worker("a")));
        var model = new PatternModel.Conditional(config, List.of(), null);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("branches")
            && e.message().contains("non-empty"));
    }

    @Test
    void rejectsHtnWithoutRootTask() {
        var config = config(List.of(AgentModel.worker("a")));
        var model = new PatternModel.Htn(config, null);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("rootTask")
            && e.message().contains("required"));
    }

    @Test
    void rejectsDebateWithZeroMaxRounds() {
        var config = config(List.of(AgentModel.worker("a"), AgentModel.worker("b")));
        var model = new PatternModel.Debate(config, 0, null);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("maxRounds")
            && e.message().contains("positive"));
    }

    @Test
    void rejectsLoopWithZeroMaxIterations() {
        var config = config(List.of(AgentModel.worker("a")));
        var model = new PatternModel.Loop(config, 0, null);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("maxIterations")
            && e.message().contains("positive"));
    }

    @Test
    void rejectsEmptyAgentList() {
        var config = config(List.of());
        var model = new PatternModel.Sequence(config);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("agents")
            && e.message().contains("non-empty"));
    }

    @Test
    void rejectsNegativeMaxIterationsInTermination() {
        var config = new SharedPatternConfig(null, null, null,
            new TerminationModel.MaxIterations(-1),
            null, null, null, null, null,
            List.of(AgentModel.worker("a")), null, null);
        var model = new PatternModel.Sequence(config);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("termination")
            && e.message().contains("positive"));
    }

    @Test
    void validModelProducesNoErrors() {
        var config = config(List.of(AgentModel.worker("a"), AgentModel.worker("b")));
        var model = new PatternModel.Sequence(config);

        var errors = validator.validate(model);

        assertThat(errors).isEmpty();
    }

    @Test
    void rejectsJudgeConvergenceWithNullJudgeOnNonDebate() {
        var config = new SharedPatternConfig(null, null, null,
            new TerminationModel.JudgeConvergence(null, 10),
            null, null, null, null, null,
            List.of(AgentModel.worker("a")), null, null);
        var model = new PatternModel.Sequence(config);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("judge")
            && e.message().contains("required"));
    }

    @Test
    void allowsJudgeConvergenceWithNullJudgeOnDebate() {
        var judge = AgentModel.worker("judge");
        var config = new SharedPatternConfig(null, null, null,
            new TerminationModel.JudgeConvergence(null, 10),
            null, null, null, null, null,
            List.of(AgentModel.worker("a"), AgentModel.worker("b")), null, null);
        var model = new PatternModel.Debate(config, 5, judge);

        var errors = validator.validate(model);

        assertThat(errors).noneMatch(e -> e.field().contains("judge"));
    }

    @Test
    void resolutionValidationRejectsUnresolvableAgent() {
        var config = config(List.of(AgentModel.worker("unknown")));
        var model = new PatternModel.Sequence(config);
        AgentResolver failingResolver = agent -> {
            throw new IllegalArgumentException("Unknown agent: " + agent.name());
        };

        var errors = validator.validate(model, failingResolver);

        assertThat(errors).anyMatch(e -> e.field().contains("agents[0]")
            && e.message().contains("unknown"));
    }

    @Test
    void resolutionValidationPassesWithWorkingResolver() {
        var config = config(List.of(AgentModel.worker("known")));
        var model = new PatternModel.Sequence(config);
        AgentResolver resolver = agent -> AgentRef.external(agent.name(),
            ctx -> CompletableFuture.completedFuture(AgentResult.success(null, ctx)));

        var errors = validator.validate(model, resolver);

        assertThat(errors).isEmpty();
    }

    @Test
    void validatesComposedAgentSubPatternRecursively() {
        var innerConfig = config(List.of());
        var innerPattern = new PatternModel.Sequence(innerConfig);
        var composed = new AgentModel.Composed("comp", null, null, null, innerPattern);
        var outerConfig = config(List.of(composed));
        var model = new PatternModel.Sequence(outerConfig);

        var errors = validator.validate(model);

        assertThat(errors).anyMatch(e -> e.field().contains("agents")
            && e.message().contains("non-empty"));
    }

    private SharedPatternConfig config(List<AgentModel> agents) {
        return new SharedPatternConfig(null, null, null, null, null, null, null, null, null,
            agents, null, null);
    }
}
