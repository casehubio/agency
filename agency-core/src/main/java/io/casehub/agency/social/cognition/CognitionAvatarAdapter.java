package io.casehub.agency.social.cognition;

import io.casehub.agency.social.cognition.evolution.CognitiveEvolutionAdapter;
import io.casehub.agency.speech.Affect;
import io.casehub.agency.speech.AvatarCognition;
import io.casehub.agency.speech.SpeechPromptAssembler;
import io.casehub.eidos.api.AgentDescriptor;
import io.casehub.eidos.api.AgentRegistry;
import io.casehub.eidos.api.AssembledPrompt;
import io.casehub.eidos.api.GoalLifecycleState;
import io.casehub.neocortex.cognition.core.CognitionCore;
import io.casehub.neocortex.cognition.goal.CognitiveGoalOrchestrator;
import io.casehub.neocortex.cognition.innerlife.InnerLifeTick;
import io.casehub.neocortex.cognition.prompt.CognitionPromptRenderer;
import io.casehub.neocortex.cognition.prompt.CognitionRenderContext;
import io.casehub.neocortex.cognition.prompt.ProactiveSpeechSupport;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public class CognitionAvatarAdapter implements AvatarCognition {

    private static final System.Logger LOG = System.getLogger(CognitionAvatarAdapter.class.getName());

    private final CognitionCore core;
    private final @Nullable AgentRegistry agentRegistry;
    private final @Nullable CognitiveGoalOrchestrator cognitiveGoals;
    private final @Nullable CognitiveEvolutionAdapter evolutionAdapter;


    public CognitionAvatarAdapter(CognitionCore core,
                                  @Nullable AgentRegistry agentRegistry,
                                  @Nullable CognitiveGoalOrchestrator cognitiveGoals) {
        this(core, agentRegistry, cognitiveGoals, null);
    }

    public CognitionAvatarAdapter(CognitionCore core,
                                  @Nullable AgentRegistry agentRegistry,
                                  @Nullable CognitiveGoalOrchestrator cognitiveGoals,
                                  @Nullable CognitiveEvolutionAdapter evolutionAdapter) {
        this.core             = Objects.requireNonNull(core);
        this.agentRegistry    = agentRegistry;
        this.cognitiveGoals   = cognitiveGoals;
        this.evolutionAdapter = evolutionAdapter;
    }


    @Override
    public SpeechPromptAssembler wrapAssembler(SpeechPromptAssembler base, String agentId,
                                               String tenantId, Supplier<String> subjectIdSupplier) {
        return (userMessage, history) -> {
            var assembled = base.assemble(userMessage, history);
            // This agent's sections as of now. The core's no-argument form answers for
            // whichever agent ticked last, which is the wrong one when several share a core.
            var renderers = core.promptSections(agentId, tenantId);
            var enriched  = new StringBuilder(assembled.systemPrompt());
            var renderCtx = new CognitionRenderContext(agentId, tenantId, subjectIdSupplier.get());
            for (var renderer : renderers) {
                try {
                    var contribution = renderer.render(renderCtx);
                    if (contribution != null) {
                        enriched.append("\n\n").append(contribution);
                    }
                } catch (Exception e) {
                    LOG.log(System.Logger.Level.WARNING,
                            "Prompt renderer failed: " + renderer.getClass().getSimpleName(), e);
                }
            }
            return new AssembledPrompt(enriched.toString(), assembled.userMessage(), assembled.model());
        };
    }

    @Override
    public void initialize(String agentId, String tenantId) {
        var descriptor = resolveDescriptor(agentId, tenantId);
        core.tick(agentId, tenantId, descriptor, (aid, tid) -> Set.of());
    }

    @Override
    public void tick(String agentId, String tenantId, Set<String> activeSubjects) {
        var descriptor = resolveDescriptor(agentId, tenantId);
        core.tick(agentId, tenantId, descriptor, (aid, tid) -> activeSubjects);
        if (evolutionAdapter != null) {
            evolutionAdapter.tickIfDue(agentId, tenantId);
        }
        consumeGoalRevisions(agentId, tenantId);
    }

    @Override
    public void perceive(String agentId, String tenantId, @Nullable String subjectId, String observation) {
        var descriptor = resolveDescriptor(agentId, tenantId);
        Set<String> subjects = subjectId != null ? Set.of(subjectId) : Set.of();
        // A tick that carries an observation is the only kind on which the core appraises,
        // regulates and updates what has been building up with the speaker.
        core.tick(agentId, tenantId, descriptor, (aid, tid) -> subjects, observation, subjectId, null);
    }

    @Override
    public @Nullable String evaluateProactive(String agentId, String tenantId,
                                               String channelContext) {
        if (core.innerLife() == null || !core.config().innerLifeEnabled() || agentRegistry == null) {
            return null;
        }
        return agentRegistry.findById(agentId, tenantId)
                .map(desc -> new ProactiveSpeechSupport(core.innerLife(), desc)
                        .evaluateProactive(channelContext))
                // Only an Initiated tick carries words to speak; Silent and NonVerbal do not.
                .map(tick -> tick instanceof InnerLifeTick.Initiated initiated ? initiated.content() : null)
                .orElse(null);
    }

    @Override
    public void recordInteraction(String agentId, String tenantId,
                                  @Nullable String subjectId,
                                  String userMessage, String response) {
        core.recordInteraction(agentId, tenantId, subjectId, userMessage, response, null);
        if (core.innerLife() != null && agentRegistry != null) {
            agentRegistry.findById(agentId, tenantId)
                    .ifPresent(desc -> safeRun(() -> core.innerLife().observeResponse(desc)));
        }
    }

    @Override
    public boolean providesAffect() { return core.mood() != null; }

    @Override
    public @Nullable Affect currentAffect(String agentId, String tenantId) {
        if (core.mood() == null) return null;
        return core.mood().currentMood(agentId, tenantId)
                .map(s -> new Affect(s.pleasure(), s.arousal(), s.dominance()))
                .orElse(null);
    }

    @Override
    public List<CognitionPromptRenderer> promptSections() {
        return core.promptSections();
    }


    private void consumeGoalRevisions(String agentId, String tenantId) {
        if (cognitiveGoals == null || agentRegistry == null) return;

        for (var revision : cognitiveGoals.pendingRevisions(agentId, tenantId)) {
            if (revision.eidosGoalName() == null) continue;

            GoalLifecycleState newState = switch (revision.decaySignal()) {
                case "dormant" -> GoalLifecycleState.DORMANT;
                case "abandon" -> GoalLifecycleState.ABANDONED;
                default -> null;
            };
            if (newState == null) continue;

            try {
                agentRegistry.updateGoalLifecycleState(
                        agentId, tenantId, revision.eidosGoalName(), newState);
            } catch (Exception e) {
                LOG.log(System.Logger.Level.WARNING,
                        "Failed to transition goal '" + revision.eidosGoalName() + "'", e);
            }
        }
    }

    private @Nullable AgentDescriptor resolveDescriptor(String agentId, String tenantId) {
        if (agentRegistry == null) return null;
        return agentRegistry.findById(agentId, tenantId).orElse(null);
    }

    private void safeRun(Runnable action) {
        try {
            action.run();
        } catch (Exception e) {
            LOG.log(System.Logger.Level.WARNING, "Signal recording failed", e);
        }
    }
}
