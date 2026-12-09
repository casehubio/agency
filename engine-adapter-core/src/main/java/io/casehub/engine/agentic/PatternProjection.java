/*
 * Copyright 2026-Present The Case Hub Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.casehub.engine.agentic;

import io.casehub.agency.agentic.yaml.spec.ActivationSpec;
import io.casehub.agency.agentic.yaml.spec.AgentRefSpec;
import io.casehub.agency.agentic.yaml.spec.AggregationSpec;
import io.casehub.agency.agentic.yaml.spec.BranchSpec;
import io.casehub.agency.agentic.yaml.spec.CommunicationModeSpec;
import io.casehub.agency.agentic.yaml.spec.DecisionScopeSpec;
import io.casehub.agency.agentic.yaml.spec.DecompositionSpec;
import io.casehub.agency.agentic.yaml.spec.ExperienceReplaySpec;
import io.casehub.agency.agentic.yaml.spec.GovernanceSpec;
import io.casehub.agency.agentic.yaml.spec.JudgmentSpec;
import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import io.casehub.agency.agentic.yaml.spec.RoutingSpec;
import io.casehub.agency.agentic.yaml.spec.SwarmInvocationPolicySpec;
import io.casehub.agency.agentic.yaml.spec.TaskNodeSpec;
import io.casehub.agency.agentic.yaml.spec.TerminationSpec;
import io.casehub.agency.agentic.yaml.spec.TopologySpec;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.api.model.CaseDefinition;
import io.casehub.api.view.ActivationView;
import io.casehub.api.view.AgentRefView;
import io.casehub.api.view.AgentRetryView;
import io.casehub.api.view.AggregationView;
import io.casehub.api.view.AgreementView;
import io.casehub.api.view.AttestationView;
import io.casehub.api.view.BranchView;
import io.casehub.api.view.CbrRoutingView;
import io.casehub.api.view.CommunicationModeView;
import io.casehub.api.view.DecisionScopeView;
import io.casehub.api.view.DecompositionView;
import io.casehub.api.view.DeliberationPatternView;
import io.casehub.api.view.ExperienceReplayView;
import io.casehub.api.view.FailurePolicyView;
import io.casehub.api.view.GovernanceView;
import io.casehub.api.view.JudgmentCallerView;
import io.casehub.api.view.JudgmentTriggerView;
import io.casehub.api.view.JudgmentView;
import io.casehub.api.view.OrchestrationPatternView;
import io.casehub.api.view.OversightView;
import io.casehub.api.view.PatternProjectionProvider;
import io.casehub.api.view.PatternView;
import io.casehub.api.view.ReplanPolicyView;
import io.casehub.api.view.RoutingView;
import io.casehub.api.view.SwarmInvocationPolicyView;
import io.casehub.api.view.TaskNodeView;
import io.casehub.api.view.TerminationView;
import io.casehub.api.view.TopologyView;
import io.casehub.api.view.TrustRoutingView;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Projects {@link PatternWorkerFunction} workers of a case definition into {@link PatternView}s. */
public class PatternProjection implements PatternProjectionProvider {

  @Override
  public List<PatternView> project(CaseDefinition def) {
    if (def.getWorkers() == null) return List.of();
    List<PatternView> views = new ArrayList<>();
    for (var worker : def.getWorkers()) {
      if (worker.function() instanceof PatternWorkerFunction pwf
          && pwf.patternDefinition() != null) {
        views.add(mapPattern(pwf.patternDefinition()));
      }
    }
    return views;
  }

  private PatternView mapPattern(PatternDefinition pd) {
    return switch (pd) {
      case PatternDefinition.Supervisor s ->
          orchestration(
              "supervisor", s, null, null, null, null, null, null, null, null, null, null, null);
      case PatternDefinition.Parallel p ->
          orchestration(
              "parallel", p, null, null, null, null, null, null, null, null, null, null, null);
      case PatternDefinition.Sequence s ->
          orchestration(
              "sequence", s, null, null, null, null, null, null, null, null, null, null, null);
      case PatternDefinition.Loop l ->
          orchestration(
              "loop",
              l,
              l.maxIterations(),
              l.exitCondition(),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      case PatternDefinition.Htn h ->
          orchestration(
              "htn",
              h,
              null,
              null,
              null,
              mapTaskNode(h.rootTask()),
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      case PatternDefinition.Swarm sw ->
          orchestration(
              "swarm",
              sw,
              null,
              null,
              null,
              null,
              sw.coordinationModel(),
              sw.preFilterThreshold(),
              mapExperienceReplay(sw.experience()),
              mapInvocationPolicy(sw.invocationPolicy()),
              mapTopology(sw.topology()),
              mapDecisionScope(sw.scope()),
              mapCommunicationMode(sw.communication()));
      case PatternDefinition.Conditional c ->
          orchestration(
              "conditional",
              c,
              null,
              null,
              mapBranches(c.branches()),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      case PatternDefinition.Debate d -> debate(d);
      case PatternDefinition.Voting v -> voting(v);
    };
  }

  private OrchestrationPatternView orchestration(
      String type,
      PatternDefinition pd,
      @Nullable Integer maxIterations,
      @Nullable String exitCondition,
      @Nullable List<BranchView> branches,
      @Nullable TaskNodeView rootTask,
      @Nullable String coordinationModel,
      @Nullable Integer preFilterThreshold,
      @Nullable ExperienceReplayView experience,
      @Nullable SwarmInvocationPolicyView invocationPolicy,
      @Nullable TopologyView topology,
      @Nullable DecisionScopeView scope,
      @Nullable CommunicationModeView communication) {
    return new OrchestrationPatternView(
        "orchestration",
        type,
        pd.name(),
        pd.description(),
        pd.task(),
        mapAgents(pd.agents()),
        mapFailurePolicy(pd.failurePolicy()),
        mapRouting(pd.routing()),
        mapDecomposition(pd.decomposition()),
        mapActivation(pd.activation()),
        mapAggregation(pd.aggregation()),
        mapTerminations(pd.termination()),
        mapJudgment(pd.judgment()),
        mapGovernance(pd.governance()),
        maxIterations,
        exitCondition,
        branches,
        rootTask,
        coordinationModel,
        preFilterThreshold,
        experience,
        invocationPolicy,
        topology,
        scope,
        communication);
  }

  private DeliberationPatternView debate(PatternDefinition.Debate d) {
    return new DeliberationPatternView(
        "deliberation",
        "debate",
        d.name(),
        d.description(),
        d.task(),
        mapAgents(d.agents()),
        mapFailurePolicy(d.failurePolicy()),
        mapJudgment(d.judgment()),
        d.maxRounds(),
        d.judge() != null ? mapAgent(d.judge()) : null,
        mapRouting(d.routing()),
        mapDecomposition(d.decomposition()),
        mapActivation(d.activation()),
        mapAggregation(d.aggregation()),
        mapTerminations(d.termination()),
        mapGovernance(d.governance()));
  }

  private DeliberationPatternView voting(PatternDefinition.Voting v) {
    return new DeliberationPatternView(
        "deliberation",
        "voting",
        v.name(),
        v.description(),
        v.task(),
        mapAgents(v.agents()),
        mapFailurePolicy(v.failurePolicy()),
        mapJudgment(v.judgment()),
        null,
        null,
        mapRouting(v.routing()),
        mapDecomposition(v.decomposition()),
        mapActivation(v.activation()),
        mapAggregation(v.aggregation()),
        mapTerminations(v.termination()),
        mapGovernance(v.governance()));
  }

  private @Nullable List<AgentRefView> mapAgents(@Nullable List<AgentRefSpec> agents) {
    if (agents == null) return null;
    return agents.stream().map(this::mapAgent).toList();
  }

  private AgentRefView mapAgent(AgentRefSpec spec) {
    String type =
        switch (spec) {
          case AgentRefSpec.Worker ignored -> "worker";
          case AgentRefSpec.Human ignored -> "human";
          case AgentRefSpec.External ignored -> "external";
          case AgentRefSpec.Channel ignored -> "channel";
          case AgentRefSpec.Composed ignored -> "composed";
        };
    String channelId = spec instanceof AgentRefSpec.Channel ch ? ch.channelId() : null;
    PatternView nested =
        spec instanceof AgentRefSpec.Composed c && c.pattern() != null
            ? mapPattern(c.pattern())
            : null;
    return new AgentRefView(
        type,
        spec.name(),
        spec.description(),
        spec.capabilities(),
        spec.model(),
        channelId,
        nested);
  }

  private @Nullable RoutingView mapRouting(@Nullable RoutingSpec spec) {
    if (spec == null) return null;
    String type =
        switch (spec) {
          case RoutingSpec.FirstMatch ignored -> "first-match";
          case RoutingSpec.RoundRobin ignored -> "round-robin";
          case RoutingSpec.Sequential ignored -> "sequential";
          case RoutingSpec.LlmSelected ignored -> "llm-selected";
          case RoutingSpec.SelectAll ignored -> "select-all";
        };
    String guard = spec instanceof RoutingSpec.FirstMatch fm ? fm.guard() : null;
    return new RoutingView(type, guard);
  }

  private @Nullable AggregationView mapAggregation(@Nullable AggregationSpec spec) {
    if (spec == null) return null;
    String type =
        switch (spec) {
          case AggregationSpec.PassThrough ignored -> "pass-through";
          case AggregationSpec.CollectAll ignored -> "collect-all";
          case AggregationSpec.MajorityVote ignored -> "majority-vote";
          case AggregationSpec.Auction a -> "auction";
        };
    String auctionType = spec instanceof AggregationSpec.Auction a ? a.auctionType() : null;
    return new AggregationView(type, auctionType);
  }

  private @Nullable DecompositionView mapDecomposition(@Nullable DecompositionSpec spec) {
    if (spec == null) {
      return null;
    }
    String type =
        switch (spec) {
          case DecompositionSpec.Identity ignored -> "identity";
          case DecompositionSpec.Static ignored -> "static";
          case DecompositionSpec.Llm ignored -> "llm";
          case DecompositionSpec.Hybrid ignored -> "hybrid";
          case DecompositionSpec.Heuristic ignored -> "heuristic";
          case DecompositionSpec.Goap ignored -> "goap";
          case DecompositionSpec.CapabilityDependency ignored -> "capability-dependency";
          case DecompositionSpec.ForwardReasoning ignored -> "forward-reasoning";
        };
    List<String> methods =
        spec instanceof DecompositionSpec.Static s && s.methods() != null
            ? s.methods().stream().map(m -> m.name()).toList()
            : null;
    Integer maxDepth =
        switch (spec) {
          case DecompositionSpec.Llm l -> l.maxDepth();
          case DecompositionSpec.Hybrid h -> h.maxDepth();
          default -> null;
        };
    return new DecompositionView(type, methods, maxDepth);
  }

  private @Nullable ActivationView mapActivation(@Nullable ActivationSpec spec) {
    if (spec == null) return null;
    String type =
        switch (spec) {
          case ActivationSpec.OnDispatch ignored -> "on-dispatch";
          case ActivationSpec.MaxIterationsGuard ignored -> "max-iterations-guard";
        };
    return new ActivationView(type);
  }

  private @Nullable List<TerminationView> mapTerminations(@Nullable List<TerminationSpec> specs) {
    if (specs == null) return null;
    return specs.stream().map(this::mapTermination).toList();
  }

  private TerminationView mapTermination(TerminationSpec spec) {
    String type =
        switch (spec) {
          case TerminationSpec.MaxIterations ignored -> "max-iterations";
          case TerminationSpec.GoalReached ignored -> "goal-reached";
          case TerminationSpec.JudgeConvergence ignored -> "judge-convergence";
          case TerminationSpec.AllAgreed ignored -> "all-agreed";
          case TerminationSpec.Supervisor ignored -> "supervisor";
          case TerminationSpec.Contested ignored -> "contested";
          case TerminationSpec.Convergence ignored -> "convergence";
          case TerminationSpec.SinglePass ignored -> "single-pass";
          case TerminationSpec.AgentCount ignored -> "agent-count";
          case TerminationSpec.Accepted ignored -> "accepted";
          case TerminationSpec.TerminalOutcome ignored -> "terminal-outcome";
          case TerminationSpec.Deadline ignored -> "deadline";
        };
    Integer iterations = spec instanceof TerminationSpec.MaxIterations mi ? mi.iterations() : null;
    String when = spec instanceof TerminationSpec.GoalReached gr ? gr.when() : null;
    Integer maxDisputeRounds =
        spec instanceof TerminationSpec.Contested c ? c.maxDisputeRounds() : null;
    Double threshold = spec instanceof TerminationSpec.Convergence cv ? cv.threshold() : null;
    String timeout = spec instanceof TerminationSpec.Deadline d ? d.timeout().toString() : null;
    String role = spec instanceof TerminationSpec.Supervisor sv ? sv.role() : null;
    String signalType = spec instanceof TerminationSpec.Supervisor sv2 ? sv2.signalType() : null;
    List<String> resolvedStatuses =
        spec instanceof TerminationSpec.AllAgreed aa && aa.resolvedStatuses() != null
            ? List.copyOf(aa.resolvedStatuses())
            : null;
    AgentRefView judge =
        spec instanceof TerminationSpec.JudgeConvergence jc ? mapAgent(jc.judge()) : null;
    return new TerminationView(
        type,
        iterations,
        resolvedStatuses,
        maxDisputeRounds,
        when,
        judge,
        role,
        signalType,
        threshold,
        timeout);
  }

  private @Nullable GovernanceView mapGovernance(@Nullable GovernanceSpec spec) {
    if (spec == null) return null;
    OversightView oversight =
        spec.oversight() != null
            ? new OversightView(
                spec.oversight().classifier(),
                spec.oversight().reversible(),
                spec.oversight().candidateGroups())
            : null;
    TrustRoutingView trust =
        spec.trustRouting() != null
            ? new TrustRoutingView(
                spec.trustRouting().threshold(),
                spec.trustRouting().minimumObservations(),
                spec.trustRouting().borderlineMargin(),
                spec.trustRouting().blendFactor())
            : null;
    AttestationView attestation =
        spec.attestation() != null
            ? new AttestationView(spec.attestation().observer(), spec.attestation().capabilityTag())
            : null;
    CbrRoutingView cbr =
        spec.cbrRouting() != null
            ? new CbrRoutingView(
                spec.cbrRouting().successWeight(),
                spec.cbrRouting().gateExpiredWeight(),
                spec.cbrRouting().gateRejectedWeight(),
                spec.cbrRouting().failureWeight())
            : null;
    return new GovernanceView(oversight, trust, attestation, cbr);
  }

  private @Nullable FailurePolicyView mapFailurePolicy(@Nullable FailurePolicy fp) {
    if (fp == null) return null;
    AgentRetryView retry =
        fp.agentRetry() != null
            ? new AgentRetryView(
                fp.agentRetry().maxRetries(),
                fp.agentRetry().backoff() != null ? fp.agentRetry().backoff().toString() : null,
                fp.agentRetry().backoffStrategy() != null
                    ? fp.agentRetry().backoffStrategy().name()
                    : null,
                fp.agentRetry().onExhausted() != null ? fp.agentRetry().onExhausted().name() : null)
            : null;
    ReplanPolicyView replan =
        fp.replanPolicy() != null
            ? new ReplanPolicyView(
                fp.replanPolicy().maxReplans(),
                fp.replanPolicy().fallbackAction() != null
                    ? fp.replanPolicy().fallbackAction().name()
                    : null)
            : null;
    return new FailurePolicyView(
        fp.onRoutingFailure() != null ? fp.onRoutingFailure().name() : null,
        fp.onDeadlock() != null ? fp.onDeadlock().name() : null,
        retry,
        replan);
  }

  private @Nullable List<BranchView> mapBranches(@Nullable List<BranchSpec> branches) {
    if (branches == null) return null;
    return branches.stream()
        .map(
            b ->
                new BranchView(
                    b.condition(), b.agent() != null ? mapAgent(b.agent()) : null, b.description()))
        .toList();
  }

  private @Nullable TaskNodeView mapTaskNode(@Nullable TaskNodeSpec node) {
    if (node == null) {
      return null;
    }
    String type =
        switch (node) {
          case TaskNodeSpec.Primitive ignored -> "primitive";
          case TaskNodeSpec.Compound ignored -> "compound";
        };
    List<TaskNodeView> subtasks =
        node instanceof TaskNodeSpec.Compound c
            ? c.subtasks().stream().map(this::mapTaskNode).toList()
            : null;
    return new TaskNodeView(node.name(), type, subtasks);
  }

  private @Nullable JudgmentView mapJudgment(@Nullable JudgmentSpec spec) {
    if (spec == null) {
      return null;
    }
    JudgmentTriggerView trigger = null;
    if (spec.trigger() != null) {
      String tType =
          switch (spec.trigger()) {
            case JudgmentSpec.TriggerSpec.AlwaysYield ignored -> "always-yield";
            case JudgmentSpec.TriggerSpec.NeverYield ignored -> "never-yield";
            case JudgmentSpec.TriggerSpec.IterationBased ignored -> "iteration-based";
            case JudgmentSpec.TriggerSpec.ConfidenceThreshold ignored -> "confidence-threshold";
          };
      Double threshold =
          spec.trigger() instanceof JudgmentSpec.TriggerSpec.ConfidenceThreshold ct
              ? ct.threshold()
              : null;
      String extractor =
          spec.trigger() instanceof JudgmentSpec.TriggerSpec.ConfidenceThreshold ct2
              ? ct2.extractor()
              : null;
      Integer every =
          spec.trigger() instanceof JudgmentSpec.TriggerSpec.IterationBased ib ? ib.every() : null;
      trigger = new JudgmentTriggerView(tType, threshold, extractor, every);
    }
    JudgmentCallerView caller = null;
    if (spec.caller() != null) {
      String cType =
          switch (spec.caller()) {
            case JudgmentSpec.CallerSpec.Single ignored -> "single";
            case JudgmentSpec.CallerSpec.FanOut ignored -> "fan-out";
            case JudgmentSpec.CallerSpec.EscalationChain ignored -> "escalation-chain";
          };
      String callerName =
          spec.caller() instanceof JudgmentSpec.CallerSpec.Single s ? s.callerName() : null;
      List<String> callerNames =
          switch (spec.caller()) {
            case JudgmentSpec.CallerSpec.FanOut fo -> fo.callerNames();
            case JudgmentSpec.CallerSpec.EscalationChain ec -> ec.callerNames();
            default -> null;
          };
      AgreementView agreement = null;
      if (spec.agreement() != null) {
        String aType =
            switch (spec.agreement()) {
              case JudgmentSpec.AgreementSpec.Unanimous ignored -> "unanimous";
              case JudgmentSpec.AgreementSpec.Majority ignored -> "majority";
              case JudgmentSpec.AgreementSpec.Threshold ignored -> "threshold";
            };
        Integer minAgreements =
            spec.agreement() instanceof JudgmentSpec.AgreementSpec.Threshold t
                ? t.minAgreements()
                : null;
        agreement = new AgreementView(aType, minAgreements);
      }
      caller = new JudgmentCallerView(cType, callerName, callerNames, agreement);
    }
    return new JudgmentView(trigger, caller);
  }

  private @Nullable ExperienceReplayView mapExperienceReplay(@Nullable ExperienceReplaySpec spec) {
    if (spec == null) {
      return null;
    }
    return new ExperienceReplayView(spec.maxTraces(), spec.minSimilarity());
  }

  private @Nullable SwarmInvocationPolicyView mapInvocationPolicy(
      @Nullable SwarmInvocationPolicySpec spec) {
    if (spec == null) {
      return null;
    }
    return new SwarmInvocationPolicyView(
        spec.maxCalls(),
        spec.maxTokens(),
        spec.reserveFraction(),
        spec.maxCallsPerAgent(),
        spec.maxTokensPerAgent());
  }

  private @Nullable TopologyView mapTopology(@Nullable TopologySpec spec) {
    if (spec == null) {
      return null;
    }
    String type =
        switch (spec) {
          case TopologySpec.Swarm ignored -> "swarm";
          case TopologySpec.Hive ignored -> "hive";
          case TopologySpec.Mesh ignored -> "mesh";
          case TopologySpec.Many ignored -> "many";
          case TopologySpec.MultiSwarm ignored -> "multi-swarm";
          case TopologySpec.Distributed ignored -> "distributed";
        };
    return new TopologyView(type);
  }

  private @Nullable DecisionScopeView mapDecisionScope(@Nullable DecisionScopeSpec spec) {
    if (spec == null) {
      return null;
    }
    String type =
        switch (spec) {
          case DecisionScopeSpec.Reactive ignored -> "reactive";
          case DecisionScopeSpec.TaskAdaptation ignored -> "task-adaptation";
          case DecisionScopeSpec.FullAutonomy ignored -> "full-autonomy";
        };
    return new DecisionScopeView(type);
  }

  private @Nullable CommunicationModeView mapCommunicationMode(
      @Nullable CommunicationModeSpec spec) {
    if (spec == null) {
      return null;
    }
    String type =
        switch (spec) {
          case CommunicationModeSpec.Stigmergy ignored -> "stigmergy";
          case CommunicationModeSpec.DirectMessaging ignored -> "direct-messaging";
          case CommunicationModeSpec.Broadcast ignored -> "broadcast";
          case CommunicationModeSpec.GroupChannel ignored -> "group-channel";
        };
    return new CommunicationModeView(type);
  }
}
