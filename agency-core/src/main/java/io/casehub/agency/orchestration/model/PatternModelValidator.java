package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;
import java.util.ArrayList;
import java.util.List;

public class PatternModelValidator {

    public List<ValidationError> validate(PatternModel model) {
        var errors = new ArrayList<ValidationError>();
        validateSharedConfig(model.config(), errors);
        validatePatternSpecific(model, errors);
        validateTermination(model.config().termination(), model, errors);
        validateComposedAgents(model.config().agents(), errors);
        return List.copyOf(errors);
    }

    public List<ValidationError> validate(PatternModel model, AgentResolver resolver) {
        var errors = new ArrayList<>(validate(model));
        validateAgentResolution(model.config().agents(), resolver, errors);
        return List.copyOf(errors);
    }

    private void validateSharedConfig(SharedPatternConfig config, List<ValidationError> errors) {
        if (config.agents().isEmpty()) {
            errors.add(new ValidationError("config.agents", "agents list must be non-empty"));
        }
    }

    private void validatePatternSpecific(PatternModel model, List<ValidationError> errors) {
        switch (model) {
            case PatternModel.Conditional c -> {
                if (c.branches().isEmpty()) {
                    errors.add(new ValidationError("branches",
                        "branches must be non-empty for Conditional pattern"));
                }
            }
            case PatternModel.Htn h -> {
                if (h.rootTask() == null) {
                    errors.add(new ValidationError("rootTask",
                        "rootTask is required for Htn pattern"));
                }
            }
            case PatternModel.Debate d -> {
                if (d.maxRounds() <= 0) {
                    errors.add(new ValidationError("maxRounds",
                        "maxRounds must be positive"));
                }
            }
            case PatternModel.Loop l -> {
                if (l.maxIterations() <= 0) {
                    errors.add(new ValidationError("maxIterations",
                        "maxIterations must be positive"));
                }
            }
            default -> {}
        }
    }

    private void validateTermination(@Nullable TerminationModel termination,
                                     PatternModel model, List<ValidationError> errors) {
        if (termination == null) return;
        switch (termination) {
            case TerminationModel.MaxIterations m -> {
                if (m.max() <= 0) {
                    errors.add(new ValidationError("termination.maxIterations",
                        "max must be positive"));
                }
            }
            case TerminationModel.JudgeConvergence jc -> {
                if (jc.judge() == null && !(model instanceof PatternModel.Debate)) {
                    errors.add(new ValidationError("termination.judge",
                        "judge is required for JudgeConvergence on non-Debate patterns"));
                }
                if (jc.maxIterations() <= 0) {
                    errors.add(new ValidationError("termination.maxIterations",
                        "maxIterations must be positive"));
                }
            }
            case TerminationModel.Composite c -> {
                for (var sub : c.conditions()) {
                    validateTermination(sub, model, errors);
                }
            }
            default -> {}
        }
    }

    private void validateComposedAgents(List<AgentModel> agents, List<ValidationError> errors) {
        for (var agent : agents) {
            if (agent instanceof AgentModel.Composed composed) {
                var subErrors = validate(composed.pattern());
                errors.addAll(subErrors);
            }
        }
    }

    private void validateAgentResolution(List<AgentModel> agents, AgentResolver resolver,
                                         List<ValidationError> errors) {
        for (int i = 0; i < agents.size(); i++) {
            var agent = agents.get(i);
            try {
                resolver.resolve(agent);
            } catch (Exception e) {
                errors.add(new ValidationError("agents[" + i + "]",
                    "cannot resolve agent '" + agent.name() + "': " + e.getMessage()));
            }
        }
    }
}
