# casehub-agency -- Consumer Guide

> Reusable building blocks for CaseHub applications -- LLM integration, agentic orchestration, structured conversations, trust routing, and temporal summarisation.

**GitHub:** [casehubio/agency](https://github.com/casehubio/agency)
**Tier:** Foundation-adjacent (between foundation and application)

---

## What This Module Does

Packages recurring cross-application patterns that require LLM integration, classical AI, or foundational API composition. Multi-module reactor. The artifacts most consumers use: `casehub-agency-core` (the framework-neutral code), `casehub-agency` (its CDI wiring for Quarkus) or `casehub-agency-spring` (Spring Boot auto-configuration), `casehub-agency-summarisation-api` (summarisation SPI, zero external deps), `casehub-agency-agentic-yaml` and `casehub-agency-annotations` (YAML and annotation front ends), `casehub-agency-engine-adapter` (engine integration), and `casehub-agency-speech-api` / `casehub-agency-speech-ws` (avatar speech pipeline). The speech-to-text and text-to-speech SPIs and the sherpa-onnx implementation are not in this repo: they are `casehub-connectors-voice-spi` and `casehub-connectors-voice-sherpa`.

Includes a full agentic orchestration framework with DAG-based execution plans, hybrid (static + LLM) task decomposition, composable routing/aggregation/termination strategies, and a pattern DSL for common multi-agent topologies.

## Scope Criteria

A pattern belongs in agency if it meets at least one of these criteria:

1. **Needs an LLM in the loop** -- the pattern involves LLM invocation, prompt construction, or LLM-driven decision-making
2. **Uses classical AI** -- classical planning, Bayesian reasoning, CEP (complex event processing), or similar
3. **Requires integration across foundational platform parts that the consuming module does not already depend on** -- the pattern composes across qhorus, engine, work, or eidos APIs in combinations that would otherwise force every consumer to take on new cross-module dependencies. If all dependencies are already available in the consuming module's API tier, the type belongs in that API module, not agency.

**The test:** if removing the LLM/AI/integration aspect leaves a generic utility, it belongs in platform. If removing the domain-specific aspect leaves a reusable AI-integration pattern, it belongs in agency.

## Packages

### `io.casehub.agency.communication.dispatch`

Channel dispatch utilities -- message metadata encoding, context tracking, bounded projection, and agent dispatch coordination.

| Class | Type | What it does |
|-------|------|-------------|
| `ChannelMessageMeta` | final class | Sentinel-prefixed key=value metadata headers in message bodies. Apps choose their own sentinel. Static methods: `parseMeta()`, `bodyContent()`, `encode()`, `parseInt()` |
| `ContextTracker` | class | Incremental LLM context window usage tracking via atomic counters. Thread-safe. Methods: `addContribution()`, `addInitialContribution()`, `reportAgentUsage()`, `snapshot()` |
| `ContextSnapshot` | record | Immutable snapshot of context state: `serverContributionChars`, `windowSizeChars`, `agentReportedPercent`, `messageCount`, `effectivePercent`, `thresholdExceeded` |
| `BoundedProjectionDecorator<S>` | class | Decorator wrapping any qhorus `ChannelProjection<S>` -- skips messages past a configurable bound. Consumer supplies a `ToIntFunction<MessageView>` value extraction function. |
| `ChannelAgentHandler` | interface (SPI) | Sub-task handler contract: `handles(request)`, `prepareTask(request)`, `buildResponse(channelId, senderId, llmOutput, trigger)`. First-match routing. |
| `ChannelAgentDispatcher` | class | First-match handler routing + agent invocation. Constructor takes `Function<AgentTask, String>` (agent provider), `Consumer<MessageDispatch>` (message sink), `Iterable<ChannelAgentHandler>` (handlers), and `String senderId`. Override `onError()` for app-specific error dispatch. |
| `ChannelAgentRequest` | record | Sub-task request: `channelId` (UUID), `correlationId` (String), `message` (OutboundMessage), `topic` (String) |
| `AgentTask` | record | LLM invocation payload: `systemPrompt`, `assembledInput` |
| `AgentResultParseException` | class | Runtime exception thrown when an agent's LLM output cannot be parsed. Extends `RuntimeException`. |
| `ChannelEventAdapter<E>` | class | Bridge: implements `MessageObserver`, extracts domain events via extractor function, publishes `LevelEvent<E>` to an `EventStreamBus`. Optional channel name filtering. |
| `ChannelEventPublisher<E>` | class | Reverse bridge: subscribes to `EventStreamBus<E>`, dispatches events back to qhorus channels via `MessageDispatcher`. |

### `io.casehub.agency.communication.channel.summary`

Channel summary integration -- bridges `ContentSummariser` into qhorus `SummaryUpdateHook`.

| Class | Type | What it does |
|-------|------|-------------|
| `ChannelSummariser` | class | CDI-managed `SummaryUpdateHook` implementation. Delegates to injected `ContentSummariser<Message>`. Annotated `@ApplicationScoped`. |
| `HeuristicMessageSummariser` | class | Default (non-LLM) `ContentSummariser<Message>`. Produces heuristic text summaries with participant lists, time periods, topics. Annotated `@DefaultBean @ApplicationScoped` -- replaceable by any `@ApplicationScoped ContentSummariser<Message>`. |
| `NoOpThreadSummaryStore` | class | No-op `@DefaultBean @ApplicationScoped` `ThreadSummaryStore`. `save()` returns the input unchanged, queries return empty. Prevents CDI deployment failures when no real store is on the classpath. Override with a qhorus persistence implementation. |
| `ThreadSummaryObserver` | class | `@ApplicationScoped` push-based observer -- detects DONE/FAILURE messages with correlationId, fetches thread messages via `CrossTenantMessageStore`, delegates to `ContentSummariser<Message>`, writes to `ThreadSummaryStore`. Per-correlationId concurrency guard. Async via `ManagedExecutor`. |

### `io.casehub.agency.governance.attestation`

Attestation write-path types and lifecycle observer SPI.

| Class | Type | What it does |
|-------|------|-------------|
| `AttestationIntent` | record | Full attestation payload: entryId, subjectId, verdict, confidence, capabilityTag, attestorId, actorType, attestorRole, dimensions, evidence, namespace, causedByEntryId (nullable). |
| `AttestationIntentWriter` | interface | SPI: `void write(AttestationIntent, String tenancyId)`. Implementations MUST honour the provided `entryId`. |
| `NoOpAttestationIntentWriter` | class | No-op `@DefaultBean @ApplicationScoped` `AttestationIntentWriter`. Prevents CDI deployment failures when no real writer is on the classpath. Override with a ledger-backed implementation. |
| `LifecycleAttestationObserver<E>` | interface | `@FunctionalInterface` SPI: `List<AttestationIntent> observe(E event, AttestationContext)`. Domain repos implement per event type. |
| `AttestationContext` | record | Ambient context for observers: tenancyId, caseId, capabilityTag. |

### `io.casehub.agency.governance.triage`

LLM-backed triage for intelligent failure recovery. When a coordinated execution (playbook, workflow, agent loop) fails after mechanical retry, this handler dispatches the failure context to an LLM that decides whether to retry with modifications or abandon.

| Class | Type | What it does |
|-------|------|-------------|
| `LlmTriageHandler` | class | `@ApplicationScoped` `TriageHandler` impl. Serializes `TriageContext` into a structured prompt, invokes an LLM via `StructuredAgentInvoker`, and parses the response into `TriageDecision.Retry(modifications)` or `TriageDecision.Abandon(reason)`. Graceful fallback to `Abandon` on any LLM or parse error. Displaces platform's `NoOpTriageHandler` when agency is on the classpath. |

**Progressive capability:** consumers get intelligent triage by adding `casehub-agency` to their classpath. No configuration needed -- the `@ApplicationScoped` bean displaces the platform's `@DefaultBean` `NoOpTriageHandler` automatically.

### `io.casehub.agency.deliberation.conversation`

Structured conversation protocol -- reusable infrastructure for multi-agent deliberation channels. Extracted from drafthouse. 27 types covering projection, fold state, rendering, epistemic common ground, and convergence detection.

**Core protocol types:**

| Class | Type | What it does |
|-------|------|-------------|
| `ConversationConstants` | final class | Protocol constants: meta key names (`ENTRY_TYPE`, `ROLE`, `ROUND`, `PRIORITY`, `SCOPE`, `LOCATION`, `POINT_ID`, `SUB_TASK_ID`, `TASK_TYPE`) and infrastructure entry types (`SUB_TASK_REQUEST`, `SUB_TASK_FINDING`, `SUB_TASK_ERROR`, `MEMO`, `FLAG_HUMAN`, `RESTART_CONTEXT`) and statuses (`STATUS_OPEN`, `STATUS_ESCALATED`). |
| `ConversationProjection` | abstract class | Base for conversation-style channel projections. Implements `ChannelProjection<ConversationState>`. Folds channel messages into `ConversationState` by dispatching on metadata entry types. Subclass hooks: `sentinel()`, `isPointInitiator(entryType)`, `statusAfter(entryType)`, `skipEntryTypes()`. |
| `ConversationFold` | final class | Pure state-transition operations on `ConversationState`. Static methods: `createPoint()`, `respondToPoint()`, `reprioritisePoint()`, `flagHuman()`, `addMemo()`, `requestSubTask()`, `completeSubTask()`, `errorSubTask()`. No I/O, no parsing. |
| `ConversationRenderer` | class | Renders `ConversationState` into Markdown. Supports topic grouping, epistemic badges, convergence signal display, obligation chains, reaction counts, sub-task findings. Configurable via `ConversationRendererConfig`. |
| `ConversationRendererConfig` | record | Configuration for `ConversationRenderer`: status emoji, priority labels, entry-type labels, role labels, message-type labels, resolved/escalated status sets, booleans for `groupByTopic`, `showObligationChain`, `showEpistemicStatus`, `showConvergenceSignal`. Has a `Builder`. |

**State types:**

| Class | Type | What it does |
|-------|------|-------------|
| `ConversationState` | record | Top-level immutable state: `points` (Map<String, ConversationPoint>), `humanFlags` (List<FlagEntry>), `memos` (List<RoundMemo>), `subTaskFindings` (Map<String, SubTaskFinding>) |
| `ConversationPoint` | record | Single discussion point: `id`, `topic`, `classification` (PointClassification), `thread` (List<ThreadEntry>), `status` (String) |
| `ThreadEntry` | record | Thread entry: `entryId`, `messageId` (Long), `messageType`, `sender`, `createdAt`, `role`, `round`, `entryType`, `content` |
| `PointClassification` | record | Classifies a point: `priority` (Priority), `scope`, `location` |
| `Priority` | enum | `HIGH`, `MEDIUM`, `LOW` |
| `FlagEntry` | record | Human-escalation flag: `entryId`, `round`, `role`, `content` |
| `RoundMemo` | record | Agent working notes: `role`, `round`, `content` |
| `SubTaskFinding` | record | Sub-task lifecycle: `subTaskId`, `taskType`, `requestedBy`, `pointId`, `finding`, `errorReason`, `status` (TaskStatus) |
| `RenderContext` | record | Optional rendering enrichments: `reactions` (Map), `commonGround` (CommonGroundState), `convergence` (ConvergenceSignal), `progress` (Map). Has `EMPTY` singleton, `withReactions()`, and `withProgress()` factories. |

**Epistemic common ground:**

| Class | Type | What it does |
|-------|------|-------------|
| `CommonGroundAnalyser` | final class | `analyse(ConversationState, EpistemicRule) -> CommonGroundState`. Partitions points into established, pending, and disputed. |
| `CommonGroundState` | record | Maps of `establishedFacts`, `pendingClaims`, `disputedPoints` -- each keyed by point ID to `GroundedFact`. |
| `GroundedFact` | record | Fact from common-ground analysis: `pointId`, `topic`, `status` (EpistemicStatus), `content`, `acknowledgedBy`, `disputedBy`, `round`. |
| `EpistemicRule` | @FunctionalInterface | Classifies a point's epistemic status. Composable via `and()` (most-restrictive) and `or()` (most-permissive). |
| `EpistemicRules` | final class | Built-in rules: `explicitAcknowledgement(minParticipants)`, `tacitAcceptance(windowRounds)`, `commitmentResolution()`. |
| `EpistemicStatus` | enum | `ESTABLISHED`, `PENDING`, `DISPUTED` |
| `ParticipantContext` | record | Aggregated participation data: `allParticipants`, `respondedBy`, `acknowledgedBy`, `completedBy`, `disputedBy`, `failedBy`, `roundsSinceLastActivity`. |

**Convergence detection:**

| Class | Type | What it does |
|-------|------|-------------|
| `ConvergenceAnalyser` | final class | `analyse(ConversationState, CommonGroundState, ConvergencePolicy, recentWindow) -> ConvergenceSignal`. Builds `ConvergenceContext` and delegates to policy. |
| `ConvergenceSignal` | record | Assessment: `state` (ConvergenceState), `origin`, `reason`. |
| `ConvergenceState` | enum | `PROGRESSING`, `CONVERGING`, `CONSENSUS`, `DEADLOCK`, `DIMINISHING_RETURNS` |
| `ConvergenceContext` | record | Metrics: `totalPoints`, `establishedCount`, `pendingCount`, `disputedCount`, `recentSimilarity`, `messageLengthTrend`, `roundsSinceNewPoint`, `roundsSinceStatusChange`, `recentMessageTypeCounts`. |
| `ConvergencePolicy` | @FunctionalInterface | Strategy for evaluating convergence: `evaluate(state, commonGround, context) -> ConvergenceSignal`. |
| `ConvergencePolicies` | final class | Built-in policies: `structural(similarityThreshold, staleRounds)`, `commonGroundRatio(consensusThreshold, deadlockDisputeRatio)`, `composite(policies...)`. |

### `io.casehub.agency.deliberation.conversation.orchestration`

Autonomous multi-agent conversation orchestrator -- composes `ConversationProjection`, `PartitionedObservationService`, pluggable turn policies, and `TerminationCondition` into a self-driving conversation loop. Applications wire it into their `ChannelBackend` with domain-specific context injection only.

**SPIs:**

| Class | Type | What it does |
|-------|------|-------------|
| `TurnPolicy` | interface | Determines which agents respond next. Receives `ConversationState`, `TurnContext`, and the participant list. Returns a list (empty = silence). |
| `PromptAssembler` | @FunctionalInterface | Assembles per-agent prompts from the agent's observation drain and conversation state. Override to inject domain context (document content, selection scope). |
| `ResponseMessageBuilder` | @FunctionalInterface | Converts an agent's `AgentResult` into a `MessageView` the projection can fold. Override for domain-specific entry type determination. |
| `ConversationListener` | @FunctionalInterface | Optional per-dispatch callback: `onDispatch(ConversationState, TerminationDecision, int dispatchCount, Duration elapsed)`. Fires after each termination check in the conversation loop. Wire via the 10-arg constructor. Use for progress broadcasting (e.g., WebSocket push of convergence state). |

**Core types:**

| Class | Type | What it does |
|-------|------|-------------|
| `ConversationOrchestrator` | class | Composition root. Constructor takes projection, observation service, turn policy, termination condition, agent invoker, prompt assembler, response builder, response dispatcher, participant list, and optional `ConversationListener`. `converse(MessageView) -> Uni<ConversationOutcome>` runs the full conversation loop. `terminate()` stops from outside. |
| `ConversationOutcome` | record | Result: `finalState`, `terminationDecision`, `agentResults`, `dispatchCount`, `elapsed`. |
| `AgentParticipant` | record | Agent identity + role + system prompt. `agentId()` delegates to `agentRef.name()`. |
| `TurnContext` | record | Turn-relevant fields: `senderId`, `targetId` (nullable), `entryType`, `metadata`. Extracted from `MessageView` by the orchestrator. |

**Standard turn policies:**

| Class | Type | What it does |
|-------|------|-------------|
| `RoundRobinTurnPolicy` | class | Strict alternation through participants. Stateless -- derives next from `ConversationState`. |
| `AddressedTurnPolicy` | class | Respond when message target matches agent role. Null target = silence. |
| `PointAddressedTurnPolicy` | class | Respond to unresolved OPEN/ACTIVE points not yet responded to by the agent's role. |
| `FreeTurnPolicy` | class | All participants except the sender respond. Pair with `MaxIterationsTermination` as a safety valve. |

**Conversation-specific termination conditions** (all implement `TerminationCondition<ConversationState>`):

| Class | Type | What it does |
|-------|------|-------------|
| `AllAgreedTermination` | class | Complete when all points have a resolved status (configurable set, e.g., AGREED, VERIFIED). |
| `SupervisorTermination` | class | Complete when a supervisor-role agent signals end with a configurable entry type. |
| `ContestedEscalation` | class | Escalate when any DISPUTED point exceeds a dispute-round threshold. |
| `CompositeTermination` | class | Evaluates conditions in order; first non-Continue decision wins. |

**Wiring example (drafthouse debate):**

```java
var participants = List.of(
    new AgentParticipant(reviewerRef, "REV", reviewerSystemPrompt),
    new AgentParticipant(implementorRef, "IMP", implementorSystemPrompt)
);

var orchestrator = new ConversationOrchestrator(
    new DebateChannelProjection(),
    observationService,
    new RoundRobinTurnPolicy(),
    new CompositeTermination(List.of(
        new MaxIterationsTermination<>(20),
        new AllAgreedTermination(Set.of("AGREED", "VERIFIED")),
        new ContestedEscalation(3)
    )),
    debateAgentInvoker,
    new DebatePromptAssembler(documentContent, selectionScope),
    debateResponseBuilder,
    message -> messageService.post(channelId, message),
    participants
);

ConversationOutcome outcome = orchestrator.converse(triggeringMessage)
    .await().indefinitely();
```

### `io.casehub.agency.deliberation.conversation.protocol`

Conversation as a qhorus `ChannelProtocol` -- advisory-based enforcement of turn-taking rules, consecutive-message limits, and convergence thresholds. Uses `DefaultConversationProjection` internally (concrete `ConversationProjection` with general-purpose defaults).

| Class | Type | What it does |
|-------|------|-------------|
| `ConversationProtocol` | class | `@ApplicationScoped` `ChannelProtocol` impl. Projection caching per channel, policyOverrides per-call. |
| `ConversationRules` | final class | Pure, immutable. `defaults()`, `builder()`, `withOverrides(Map)`. Structural rules (non-participant sender) + policy rules (turn-policy, max-consecutive, convergence-threshold). |
| `DefaultConversationProjection` | class | Concrete `ConversationProjection` -- all non-infrastructure entry types are point initiators. |

**policyOverrides:**

| Key | Values | Default |
|-----|--------|---------|
| `conversation.turn-policy` | `round-robin`, `free-form`, `moderated` | `free-form` |
| `conversation.max-consecutive` | integer | `2` |
| `conversation.convergence-threshold` | 0.0-1.0 | none |

### `io.casehub.agency.deliberation.normative`

Generic normative conflict resolution — resolves conflicts between competing norm decisions. When multiple norms (e.g., risk classifiers, policy rules) produce contradictory decisions, a `ConflictResolutionStrategy<T>` determines which one wins.

| Class | Type | What it does |
|-------|------|-------------|
| `ConflictResolutionStrategy<T>` | interface | `@FunctionalInterface`: `NormResolution<T> resolve(List<NormDecision<T>>)`. |
| `NormDecision<T>` | record | Decision wrapped with norm metadata: source, priority, specificity, establishedAt. |
| `NormResolution<T>` | record | Resolution outcome: winner, overridden list, reason, method. |
| `NormSpecificity` | enum | UNIVERSAL → DOMAIN → TENANT → CASE_TYPE → INSTANCE. |
| `PriorityResolution<T>` | record | Lowest priority value wins. |
| `SpecificityResolution<T>` | record | Most specific norm wins (lex specialis). |
| `RecencyResolution<T>` | record | Most recently established norm wins (lex posterior). |
| `MostRestrictiveResolution` | record | Typed to `RiskDecision` — GateRequired beats Autonomous. |
| `EscalationResolution<T>` | record | Always escalates when any conflict exists. |

**Usage with oversight:**

```java
var decisions = List.of(
    new NormDecision<>(
        "clinical-classifier", new RiskDecision.GateRequired("AE grade 4", true, null, null, null, null, null),
        1, NormSpecificity.DOMAIN, Instant.now()),
    new NormDecision<>(
        "default-classifier", new RiskDecision.Autonomous(),
        10, NormSpecificity.UNIVERSAL, Instant.now())
);
var resolution = new PriorityResolution<RiskDecision>().resolve(decisions);
// resolution.winner() = clinical-classifier (priority 1 beats 10)
```

### `io.casehub.agency.deliberation.negotiation`

Negotiation channel protocol -- reusable `ChannelProjection<NegotiationState>` for proposal/counter-proposal exchange. Uses the PROPOSE MessageType (commissive speech act, qhorus#395). Supports bilateral (two-party alternating) and mediator-coordinated multilateral (N-party with configurable quorum).

| Class | Type | What it does |
|-------|------|-------------|
| `NegotiationProjection` | class | Concrete `ChannelProjection<NegotiationState>`. Constructor: `(Set<String> parties, AcceptancePolicy)`. Dispatches on PROPOSE/DONE/DECLINE. Party set required upfront. `apply()` never throws. |
| `NegotiationFold` | final class | Pure static state transitions: `propose()`, `accept()`, `reject()`, `agree()`, `deadlock()`, `withdraw()`. |
| `NegotiationState` | record | Immutable state: `proposals` (ordered chain), `parties`, `responses` (per-party to active proposal), `outcome`. |
| `Proposal` | record | Individual proposal: proposalId, proposer, content, round, createdAt, status. |
| `Response` | record | Per-party response: party, decision, reason, respondedAt. |
| `AcceptancePolicy` | interface | `boolean isAccepted(NegotiationState)`, `default boolean isImpossible(NegotiationState)` (returns false). Deadlock detection: majority/threshold override `isImpossible()` to detect when acceptance is unreachable. |
| `UnanimousAcceptance` | record | All non-proposer parties must accept. |
| `MajorityAcceptance` | record | >50% of non-proposer parties. |
| `ThresholdAcceptance` | record | At least N acceptances. |
| `NegotiationRenderer` | class | Renders state as Markdown: current proposal, responses, pending parties, history. |
| `NegotiationOutcome` | enum | PENDING, AGREED, DEADLOCKED, WITHDRAWN. |
| `ProposalStatus` | enum | ACTIVE, SUPERSEDED, ACCEPTED, REJECTED. |

**Termination conditions** (implement `TerminationCondition<NegotiationState>` from agentic.termination):

| Class | What it does |
|-------|-------------|
| `MaxRoundsTermination` | Complete after the max round is fully responded to by all non-proposer parties. |
| `AcceptedTermination` | Complete when outcome == AGREED. |
| `TerminalOutcomeTermination` | Complete for AGREED, Failed for DEADLOCKED/WITHDRAWN. |
| `DeadlineTermination` | Complete when `clock.instant()` exceeds the configured deadline. Accepts `Clock` for testability (default `Clock.systemUTC()`). |
| `NegotiationCompositeTermination` | First-non-Continue-wins composition. |

**Consensus Gate pattern** (composition, not a separate type):

A consensus gate (named M-of-N approval) composes directly from negotiation types -- no dedicated `ConsensusProjection` needed:

```java
// Consensus gate: 2-of-3 approval
var consensus = new NegotiationProjection(
    Set.of("chair", "voter-a", "voter-b", "voter-c"),
    new ThresholdAcceptance(2)
);
// Chair posts PROPOSE with the motion, voters respond DONE (approve) or DECLINE (reject).
// ThresholdAcceptance fires AGREED when 2 voters accept.
// For unanimous: use UnanimousAcceptance. For majority: MajorityAcceptance.
```

### `io.casehub.agency.deliberation.negotiation.protocol`

Negotiation as a qhorus `ChannelProtocol` -- advisory-based enforcement of negotiation rules (max rounds, deadlines, turn order, acceptance policy).

| Class | Type | What it does |
|-------|------|-------------|
| `NegotiationProtocol` | class | `@ApplicationScoped` `ChannelProtocol` impl. Projection caching per channel, policyOverrides per-call. |
| `NegotiationRules` | final class | Pure, immutable. `defaults()`, `builder()`, `withOverrides(Map)`. Structural rules (terminal state, non-participant, orphan accept/reject) + policy rules (max-rounds, deadline, turn-order). |

### `io.casehub.agency.deliberation.judgment.protocol`

Judgment as a qhorus `ChannelProtocol` -- advisory-based enforcement of quorum-based approval gates. Reviewers submit verdicts via DONE (approve) or DECLINE (reject) message types.

| Class | Type | What it does |
|-------|------|-------------|
| `JudgmentProtocol` | class | `@ApplicationScoped` `ChannelProtocol` impl. Projection caching per channel, policyOverrides per-call. |
| `JudgmentRules` | final class | Pure, immutable. `defaults()`, `builder()`, `withOverrides(Map)`. Structural rules (terminal state, non-reviewer verdict) + policy rules (agreement type, min-reviewers, escalation). |
| `JudgmentProjection` | class | `ChannelProjection<JudgmentState>`. Constructor: `(Set<String> reviewers)` or `(Set<String> reviewers, JudgmentAgreementPolicy)`. DONE → approve, DECLINE → reject. After all reviewers submit, evaluates agreement → APPROVED or REJECTED. ESCALATED is orchestrator-only (via `JudgmentPolicy`). Uses `message.createdAt()` for timestamps. Subject captured from non-reviewer messages only. |
| `JudgmentAgreementPolicy` | interface | `@FunctionalInterface`: `boolean isAgreed(JudgmentState)`. Projection-level agreement evaluation. |
| `UnanimousJudgmentAgreement` | record | All reviewers approve. |
| `MajorityJudgmentAgreement` | record | >50% approve. |
| `ThresholdJudgmentAgreement` | record | At least N approvals (validates N >= 1). |
| `JudgmentState` | record | `reviewers`, `verdicts`, `outcome`, `subject`. Methods: `pendingReviewers()`, `hasAllReviewed()`, `approvalCount()`, `rejectionCount()`. |
| `JudgmentFold` | final class | Pure static transitions: `submitVerdict()`, `approve()`, `reject()`, `escalate()`. |
| `JudgmentVerdict` | record | `reviewer`, `decision` (APPROVE/REJECT), `reason`, `respondedAt`. |
| `JudgmentOutcome` | enum | PENDING, APPROVED, REJECTED, ESCALATED. `isTerminal()`. |

**policyOverrides:**

| Key | Values | Default |
|-----|--------|---------|
| `judgment.agreement` | `unanimous`, `consensus`, `majority` | `consensus` |
| `judgment.min-reviewers` | integer | `2` |
| `judgment.escalation` | `none`, `chain` | `none` |

### `io.casehub.agency.core`

Compositional agentic orchestration framework -- ten sub-packages implementing five SPIs for routing, decomposition, activation, aggregation, and termination, plus execution drivers, accountability listeners, and pre-composed pattern builders.

#### Root types (`agentic`)

| Class | Type | What it does |
|-------|------|-------------|
| `AgentRef` | sealed interface | Extends `ExecutorRef`. Five variants: `WorkerAgent(Worker)`, `ChannelAgent(UUID, ChannelAgentHandler)`, `HumanAgent(WorkItemCreateRequest)`, `ExternalAgent(label, Function)`, `ComposedAgent(ExecutionModel)`. Static factories: `worker()`, `channel()`, `human()`, `external()`, `composed()`. |
| `AgentResult` | record | Execution result: `agent`, `output`, `duration`, `status` (AgentResultStatus enum: SUCCESS, FAILURE, TIMEOUT, DECLINED). Static factories: `success()`, `failure()`, `timeout()`, `declined()`. |
| `RoutingCandidate` | record | Agent candidate for routing: `ref` (AgentRef), `descriptor` (nullable AgentDescriptor). |
| `FailurePolicy` | record | Error handling configuration: `onRoutingFailure` (FAIL/RETRY_BROADER/ESCALATE), `onDeadlock` (FAIL/ESCALATE/RETRY_DIFFERENT), `agentRetry` (AgentRetryPolicy). Inner types: `AgentRetryPolicy` (maxRetries, backoff, strategy, onExhausted), `BackoffStrategy` (FIXED/EXPONENTIAL/EXPONENTIAL_WITH_JITTER). |
| `AgentCardSupport` | final class | Utility: `buildCard(candidate, slot)` and `candidateName(candidate, slot)` for rendering agent descriptions in prompts. |

#### `agentic.routing` -- Routing SPI

| Class | Type | What it does |
|-------|------|-------------|
| `RoutingStrategy<T>` | interface | SPI: `route(RoutingContext<T>) -> RoutingDecision` |
| `RoutingContext<T>` | record | Context: `task` (String), `candidates` (List<RoutingCandidate>), `state` (T), `iteration` (int — zero-based loop counter for stateless strategies) |
| `RoutingDecision` | sealed interface | Five outcomes: `Selected(agents, reason)`, `Unresolvable(reason)`, `Escalate(reason)`, `SwarmAssignment(agents, teams, strategy, reason)`, `Done(result)` — `Done` signals the routing strategy considers the task complete (e.g. LLM supervisor) |
| `Routing` | final class | Factory: `firstMatch(Predicate)`, `roundRobin()`, `sequential()`, `llmSelected(AgentProvider)` |
| `FirstMatchRouting<T>` | class | Selects first candidate matching a predicate |
| `RoundRobinRouting<T>` | class | Stateless — cycles through candidates using `RoutingContext.iteration()` modulo candidate count |
| `SequentialRouting<T>` | class | Stateless — advances in order using `RoutingContext.iteration()`; returns `Unresolvable` when exhausted |
| `LlmSelectedRouting<T>` | class | LLM-driven agent selection via JSON prompt/response. Handles "done" response. |
| `StageGate` | interface | Stage binding control: `allStagedBindings()`, `activeStagedBindings()` |
| `StageAwareCandidateSupplier` | class | Filters routing candidates by active staged bindings via a `StageGate`. Implements `Supplier<List<RoutingCandidate>>`. |

#### `agentic.decomposition` -- Decomposition SPI

| Class | Type | What it does |
|-------|------|-------------|
| `Decomposition` | final class | Factory: `none()`, `staticTree()`, `goap()`, `hybrid(AgentProvider)` (4 overloads), `heuristic(DecompositionHeuristic)`, `method(Predicate, DecompositionStrategy)`, `sequence(TaskNode...)`, `primitive(AgentRef)`, `compound(name, methods)`, `planned(description, AgentRef)` |
| `Tasks` | final class | Tree construction DSL: `primitive()` (4 overloads), `planned()` (2 overloads), `compound()` (2 overloads), `decompose()` (2 overloads) |
| `PrimitiveTask<T>` | record | Implements `TaskNode.LeafTask<T>`. Fields: `id`, `createdAt`, `description`, `agent` (AgentRef), `precondition` (Predicate<T>), `effect` (Consumer<T>), `outputContract`. |
| `PlannedTask<T>` | record | Implements `TaskNode.LeafTask<T>`. Fields: `id`, `createdAt`, `description`, `agent`, `rationale`, `outputContract`. For LLM-decomposed tasks. |
| `OutputContract` | @FunctionalInterface | Task output validation: `validate(Object)`. Composable via `and()`. Static factories: `nonNull()`, `type(Class)`, `of(Predicate)`. |
| `DecompositionHeuristic<T>` | @FunctionalInterface | Scores decomposition methods: `evaluate(CompoundTask, methods, context) -> Uni<List<ScoredMethod>>` |
| `ScoredMethod<T>` | record | Heuristic output: `method` (DecompositionMethod), `score` (double) |
| `IdentityDecomposition<T>` | class | Pass-through -- wraps single task as-is |
| `StaticDecomposition<T>` | class | Pre-defined task breakdown via `DecompositionMethod` guard evaluation; pre-filters methods whose `estimatedCost`/`estimatedDuration` exceed `context.constraints()` before guard evaluation |
| `ForwardReasoningDecomposition<T>` | class | SHOP-style forward reasoning -- applies `PrimitiveTask.effect()` to projected state copy during planning |
| `LlmDecomposition<T>` | class | LLM-driven decomposition. Recursive multi-level planning via `maxDepth`. Parses JSON response to create `PlannedTask` or `CompoundTask` nodes. |
| `HybridDecomposition<T>` | class | Static-first with LLM fallback. Passes `staticFailureHint` from failed static method to LLM context. |
| `GoalOrientedDecomposition<T>` | class | GOAP backward-chaining: matches goal types to agent capabilities via preconditions/effects, builds dependency DAG. Returns `"goap"` from `id()`. |
| `HeuristicDecomposition<T>` | class | Ranked method selection via pluggable `DecompositionHeuristic<T>` with backtracking on `NoMethodMatchedException`. Returns `"heuristic"` from `id()`. |
| `LlmDecompositionHeuristic<T>` | class | LLM-as-heuristic: asks LLM to score each decomposition method 0.0-1.0. Falls back to equal scores on failure. |
| `StructuralCostHeuristic<T>` | class | Structural cost estimation: scores by negative estimated cost. Leaf=1, compound=min of methods, opaque=configurable default. |
| `CompositeHeuristic<T>` | class | Weighted combination of multiple heuristics with min-max normalisation. Inner type: `WeightedHeuristic<T>(heuristic, weight)`. |
| `NoMethodMatchedException` | class | Extends `IllegalStateException`. Fields: `taskName`, `methodCount`. Thrown when no decomposition method's guard matches. |
| `AgenticDecompositionContext<T>` | record | Implements `DecompositionContext<T>`. Fields: `state`, `agents`, `depth`, `staticFailureHint`, `subtaskDescription`, `parentGoal`, `siblingNames`, `decomposer`, `planningConstraints`. Overrides `constraints()` to return `planningConstraints` (defaults to `unconstrained()` when null). |
| `GoapDecompositionContext<T>` | record | Implements `DecompositionContext<T>`. Fields: `state`, `agents`, `depth`, `goalTypes`, `availableTypes`. |

#### `agentic.activation` -- Activation SPI

| Class | Type | What it does |
|-------|------|-------------|
| `ActivationRule<T>` | interface | SPI: `shouldActivate(ActivationContext<T>) -> Uni<Boolean>` |
| `ActivationContext<T>` | record | Context: `event`, `state` (T), `agent` (AgentRef), `activationCount`, `lastAggregationResult` (Optional), `consecutiveIdleActivations` |
| `Activation` | final class | Factory: `onExplicitDispatch()`, `maxIterations(int)` |
| `OnExplicitDispatch<T>` | class | Always activates (returns true) |
| `MaxIterationsGuard<T>` | class | Activates while `activationCount < maxIterations` |

#### `agentic.aggregation` -- Aggregation SPI

| Class | Type | What it does |
|-------|------|-------------|
| `AggregationStrategy<T>` | interface | SPI: `aggregate(List<AgentResult>, AggregationContext<T>) -> Uni<AggregationResult>` |
| `AggregationContext<T>` | record | Context: `state` (T) |
| `AggregationResult` | sealed interface | Three outcomes: `Resolved(value)`, `Partial(collected, remaining)`, `Deadlocked(reason)` |
| `Aggregation` | final class | Factory: `passThrough()`, `collectAll()`, `majorityVote()` |
| `PassThrough<T>` | class | Returns last result's output as `Resolved` |
| `CollectAll<T>` | class | Collects all results into `Resolved(List)` |
| `MajorityVote<T>` | class | Counts output occurrences; returns winner or `Deadlocked` on tie |

#### `agentic.termination` -- Termination SPI

| Class | Type | What it does |
|-------|------|-------------|
| `TerminationCondition<T>` | interface | SPI: `evaluate(TerminationContext<T>) -> TerminationDecision`. Composable via `or(other)` (either can terminate) and `and(other)` (both must agree). Priority-aware: Escalate > Failed > Complete > Continue. |
| `TerminationContext<T>` | record | Context: `state` (T), `iterationCount`, `elapsed` (Duration), `results` (List<AgentResult>) |
| `TerminationDecision` | sealed interface | Four outcomes: `Continue` (singleton INSTANCE), `Complete(result)`, `Failed(reason)`, `Escalate(reason)` |
| `Termination` | final class | Factory: `goalReached(Predicate)`, `maxIterations(int)` |
| `GoalReached<T>` | class | Completes when predicate passes on state |
| `MaxIterationsTermination<T>` | class | Completes when `iterationCount >= maxIterations` |
| `JudgeConvergence<T>` | class | Invokes a judge agent with accumulated results; convergence predicate maps result to continue/complete. Safety cap at `maxIterations`. |
| `ConvergenceTermination<T>` | class | Uses `CommonGroundAnalyser` and `ConvergenceAnalyser` from the conversation package. Terminates on CONSENSUS (Complete), DEADLOCK (Escalate), or DIMINISHING_RETURNS (Complete) when confidence exceeds threshold. |

#### `agentic.model` -- Execution Model

| Class | Type | What it does |
|-------|------|-------------|
| `ExecutionModel<T>` | record | Wires the five SPIs together: `routing`, `decomposition`, `activation`, `aggregation`, `termination`, plus `candidateSupplier`, `failurePolicy`, `listeners`, `task`, `patternType`. |
| `ExecutionDriver<T>` | interface | Runs an `ExecutionModel`: `execute(model, state) -> Uni<ExecutionResult>`, `cancel()`, `state()` |
| `ExecutionResult` | sealed interface | Four outcomes: `Completed(result)`, `Failed(reason, cause)`, `Escalated(reason)`, `Cancelled()` |
| `ExecutionState` | sealed interface | Seven states: `Idle`, `Running(iteration)`, `WaitingForAgent(agent)`, `WaitingForEvent`, `Complete`, `Faulted`, `Cancelled` |
| `ExecutionEventListener` | interface | Callback SPI with default no-ops: `onRoutingDecision()`, `onActivation()`, `onAgentDispatched()`, `onAgentResult()`, `onAggregation()`, `onTermination()`, `onStateTransition()`, `onFailure()`, `onExecutionStart()`, `onExecutionComplete()`. Static method: `agentName(AgentRef)`. |
| `AgentInvoker<T>` | @FunctionalInterface | Agent dispatch: `invoke(AgentRef, T) -> Uni<AgentResult>`. Default: `withFallback(AgentInvoker)`. Static `defaultInvoker()` handles ExternalAgent/ComposedAgent, returns failure for others. |
| `ExecutionBackend<T>` | @FunctionalInterface | Top-level entry: `execute(ExecutionModel<T>, T) -> Uni<ExecutionResult>`, `cancel()` (default no-op). Static: `reactive()`, `reactive(AgentInvoker)` — return `CancellableBackend` wrapping `OrchestratedDriver`. |
| `OrchestratedDriver<T>` | class | Imperative while-loop execution driver |
| `ChoreographedDriver<T>` | class | Event-reactive execution driver |
| `PatternType` | enum | `SEQUENCE`, `PARALLEL`, `LOOP`, `CONDITIONAL`, `SUPERVISOR`, `DEBATE`, `VOTING`, `HTN`. Method: `isWorkflowShaped()` (true for first four). |

#### `agentic.channel` -- Inter-Agent Channels + Supervisor Observation

| Class | Type | What it does |
|-------|------|-------------|
| `ChannelBinding` | record | Binds a channel to execution: `channelId` (UUID), `semantic` (ChannelSemantic). |
| `ChannelConfig` | record | Channel setup: `channelManager`, `messageDispatcher`, `semantic`, `protocols`. Factory: `of(channelManager, dispatcher, semantic)`. |
| `ChannelExecutionStrategy<T>` | sealed interface | Execution strategy for channel-based agent communication. Three variants: `Conversation` (wraps ConversationOrchestrator), `FanIn` and `Barrier`. Both currently invoke the candidates one after another on the calling thread, dispatching each result to the channel as it arrives, and complete when the last candidate has returned; neither dispatches in parallel. |
| `ChannelObserver<S>` | class | Supervisor observation API. Implements both `MessageObserver` (qhorus CDI-based dispatch) and `EventSource` (ChoreographedDriver wake-up). Folds channel messages through `ChannelProjection<S>` via `AtomicReference.updateAndGet()`. `currentState()` returns the projected state. `reset()` clears state between executions. `terminateWhen(Predicate<S>)` and `asTermination(Function<S, TerminationDecision>)` create `TerminationCondition<T>` instances that read from the projection. Factory: `of(projection, channelName)`. Builder: `builder(projection).channel(name1).channel(name2).build()` for multi-channel observation. |
| `ChannelTeardownListener` | class | Cleans up channels on execution completion. |

#### `agentic.listener` -- Accountability Listeners

| Class | Type | What it does |
|-------|------|-------------|
| `OrchestrationEventType` | enum | Event categories: `EXECUTION_STARTED`, `ROUTING_DECISION`, `ACTIVATION_EVALUATED`, `AGENT_DISPATCHED`, `AGENT_RESULT`, `AGENT_FAILED`, `AGGREGATION_COMPLETED`, `TERMINATION_EVALUATED`, `EXECUTION_COMPLETED` |
| `EventLogListener` | class | Operational audit via `EventSink`. Inner type: `EventSink` (@FunctionalInterface: `record(type, Map<String, Object>)`) |
| `LedgerExecutionListener` | class | EU AI Act Art.12 compliance-grade audit via `LedgerSink`. Inner type: `LedgerSink` (@FunctionalInterface: `record(type, actorId, actorRole, Map<String, Object>)`) |
| `MetricsListener` | class | OpenTelemetry metrics via `Meter`: agent duration histogram, routing/activation counters, failure counter, execution duration/iterations histograms |

#### `agentic.pattern` -- Pattern DSL

| Class | Type | What it does |
|-------|------|-------------|
| `Patterns` | final class | Entry point: `supervisor()`, `supervisor(AgentProvider)`, `sequence()`, `loop()`, `parallel()`, `voting()`, `debate()`, `conditional()`, `htn()` |
| `SupervisorBuilder<T>` | class | LLM-selected routing (when AgentProvider given), default MaxIterationsTermination(10). Method: `stateRenderer(Function)`. |
| `SequenceBuilder<T>` | class | SequentialRouting, terminates after `agentCount` iterations |
| `LoopBuilder<T>` | class | RoundRobinRouting, configurable `maxIterations(int)` and `exitCondition(Predicate)` |
| `ParallelBuilder<T>` | class | Routes to all candidates simultaneously, CollectAll aggregation |
| `VotingBuilder<T>` | class | All candidates vote, MajorityVote aggregation. Method: `evaluators(AgentRef...)`, `strategy(AggregationStrategy)`. |
| `DebateBuilder<T>` | class | RoundRobinRouting, configurable `maxRounds(int)`. Methods: `debaters(AgentRef...)`, `judge(AgentRef)`, `convergence(TerminationCondition)` (mutually exclusive with judge). |
| `ConditionalBuilder<T>` | class | FirstMatchRouting with `when(Predicate, AgentRef)` for conditional dispatch |
| `HtnBuilder<T>` | class | HTN execution: `rootTask(TaskNode)`, flattens HTN tree via decomposition, builds dynamic ExecutionModel |

All builders extend `AbstractPatternBuilder` and provide: `route()`, `decompose()`, `activate()`, `aggregate()`, `terminate()`, `listener()`, `task()`, `backend()`, `build()` (returns ExecutionModel), `execute(T)` (builds and runs).

### `io.casehub.agency.governance.routing`

Trust routing audit types -- compliance records for trust-weighted routing decisions.

| Class | Type | What it does |
|-------|------|-------------|
| `RoutingDecisionRecord` | record | Compliance audit record: `capabilityTag`, `workerId`, `trustScoreAtRouting` (nullable Double), `thresholdApplied`, `evidenceEntryId` (UUID) |
| `TrustRoutingRequirement` | record | Compliance evidence wrapper: `requirementId`, `citation`, `mechanism`, `status` (RequirementStatus), `decisions` (List<RoutingDecisionRecord>) |
| `RequirementStatus` | enum | `CLOSED`, `PARTIAL`, `BREACHED`, `GAP` |

### `io.casehub.agency.governance.routing.agent`

AI-powered `AgentRoutingStrategy` implementations for the engine's routing pipeline. Strategies are selected by name via `StrategyResolver` (engine#634). Optional trust classification via `Instance<T>` -- activates when engine-ledger is on the consumer's classpath.

| Class | Type | What it does |
|-------|------|-------------|
| `LlmAgentRoutingStrategy` | class (@ApplicationScoped) | Strategy id: `"llm"`. LLM reasoning about which candidate best fits the task. Composable prompt enrichment via `RoutingPromptAssembler` with configurable char budget (`casehub.agency.routing.llm.prompt-budget-chars`, default: unlimited). Trust filtering via `RoutingSupport.applyTrustFilter()`. |
| `CbrAgentRoutingStrategy` | class (@ApplicationScoped) | Strategy id: `"cbr"`. Case-based evidence with similarity-weighted scoring via `ExperienceAnalyser.workerSuccessRates()`. Falls back to `AgentGraphQuery.topAgentsByOutcome()`, then `TrustCandidateClassifier.decide`. |
| `PlanCompositionAnalyser` | class (@ApplicationScoped) | `RoutingSignalProvider` (id: `"plan-composition"`). Scores candidates based on case-level outcomes in multi-step plans (planTrace.size() >= 2). |
| `PredecessorAnalyser` | class (@ApplicationScoped) | `RoutingSignalProvider` (id: `"predecessor"`). Scores candidates based on immediate predecessor context in historical plan traces. |
| `CoordinationSignalProvider` | class (@ApplicationScoped) | `RoutingSignalProvider` (id: `"coordination"`). Scores candidates by historical team composition outcomes with adaptation-guided retrieval. |
| `DispositionAwareRouting` | class (@ApplicationScoped) | `RoutingSignalProvider` (id: `"disposition"`). Personality/disposition match scoring via `AgentDisposition` and `DispositionProfile`. Extracts desired profile from case context JSON. |
| `CbrRoutingPromptSection` | class (@ApplicationScoped) | `RoutingPromptSection` -- renders historical CBR outcomes per eligible agent for LLM routing prompts. |
| `CbrOutcomeWeights` | interface (SPI) | Step-level outcome weights: `Map<RoutingOutcome, Double> weights()`. |
| `CbrCaseOutcomeWeights` | interface (SPI) | Case-level outcome weights: `Map<String, Double> weights()`. String keys for domain-dependent outcomes. |
| `CoordinationOutcomeWeights` | interface (SPI) | Case-level outcome weights for coordination scoring. Same shape as `CbrCaseOutcomeWeights`. |
| `DefaultCbrOutcomeWeights` | class (@DefaultBean) | Default step-level weights: SUCCESS=1.0, GATE_EXPIRED=0.5, GATE_REJECTED=0.25, FAILURE=0.0 |
| `DefaultCbrCaseOutcomeWeights` | class (@DefaultBean) | Default case-level weights: COMPLETED=1.0, FAULTED=0.2, CANCELLED=0.0 |
| `DefaultCoordinationOutcomeWeights` | class (@DefaultBean) | Default coordination weights: COMPLETED=1.0, FAULTED=0.2, CANCELLED=0.0 |
| `DispositionProfile` | record | Desired disposition for routing: `desired` (Map<DispositionAxis, String>), `weights` (Map<DispositionAxis, Double>). Method: `weight(axis)` defaults to 1.0. |

### `io.casehub.agency.perception.rag`

Reusable RAG retrieval worker factory -- produces engine `Worker` instances that extract queries via `QueryExtractionStrategy`, retrieve chunks from neocortex corpora via `CaseContextRetriever`, and return mapped results. Requires `casehub-neocortex-rag-api` on the consumer's classpath (provided scope in agency).

| Class | Type | What it does |
|-------|------|-------------|
| `RagRetrievalWorkerFactory` | final class (static factory) | `create(name, capabilityName, CaseContextRetriever, QueryExtractionStrategy, List<CorpusRef>, maxResults) → Worker`. Default overload with maxResults=10. Worker function calls `CaseContextRetriever.retrieve()`, maps chunks via `toMap()`, returns `WorkerResult` with `retrievedChunks` list + `summary` string. |

### `io.casehub.agency.summarisation`

Layered event summarisation framework -- temporal event accumulation with configurable window policies and pluggable summarisation strategies. Pure Java, zero CDI/Quarkus dependencies.

| Class | Type | What it does |
|-------|------|-------------|
| `EventLevel` | record | Named level in the temporal hierarchy: `name`, `ordinal` |
| `LevelEvent<E>` | record | Typed event at a specific level: `payload`, `timestamp`, `level` |
| `WindowPolicy` | record | Window boundaries: `maxAge` (ms), `maxCount`. At least one must be positive. Factory methods: `ofCount(int)`, `ofAge(long)`, `of(long, int)`. |
| `EventAccumulator<E>` | class | Thread-safe event buffer with `collect()`, `shouldEmit()`, `drain()`, `drainIfReady(now)`, `peekBuffer()` (read-only snapshot), `clear()`, `size()`. All methods synchronized. |
| `EventStreamBus<E>` | class | Predicate-based pub/sub. `subscribe(Predicate, Consumer)`, `publish(LevelEvent)`. `clearSubscriptions()`. Backed by `CopyOnWriteArrayList`. Synchronous dispatch. Subscriber exceptions are caught and logged — a throwing subscriber does not prevent delivery to remaining subscribers. |
| `Summariser<IN, OUT>` | @FunctionalInterface | Core contract: `summarise(List<LevelEvent<IN>>) -> CompletionStage<List<OUT>>`. Static: `ofSync(SyncSummariser)`. Inner type: `SyncSummariser<IN, OUT>` (@FunctionalInterface). |
| `Compactor<E>` | @FunctionalInterface | Pre-processing SPI: `compact(List<LevelEvent<E>>) -> List<LevelEvent<E>>`. Runs between drain and summarise for merge/deduplicate/filter. |
| `Tickable` | interface | Common `tick(long now)`/`flush()` contract for both `SummarisationRunner` and `KeyedSummarisationRunner`. |
| `StatefulSummariser<IN, OUT, S>` | interface | Extends `Summariser` with framework-managed state per partition: `summarise(batch, @Nullable previousState) -> SummariseResult<OUT, S>`. |
| `EmissionPolicy<IN, S>` | @FunctionalInterface | State-aware emission gating: `shouldEmit(buffered, currentState, now)`. Static `anyOf()`/`allOf()` composition. Used via builder API as alternative to `WindowPolicy`. |
| `StateStore<S>` | interface | Opt-in persistent state: `load(partitionKey)`, `store(partitionKey, state)`, `delete(partitionKey)` (default no-op). Write-through cache in runners — reads check in-memory cache first, fall back to store. `delete()` is called by runner `evictState()` methods. |
| `OutputProcessor<OUT, S>` | @FunctionalInterface | Post-summarisation processing: `process(outputs, currentState)`. Called after `summarise()`, before output bus publish. |
| `SummarisationRunner<IN, OUT>` | class | Wires accumulator -> optional compactor -> summariser -> output bus. Tick-driven via `tick(now)`. `flush()` for unconditional drain at shutdown. `evictState(partitionKey)` for lifecycle-driven state cleanup (also deletes from `StateStore`). `clear()` clears both accumulator and state. Implements `Tickable`. Detects `StatefulSummariser` and manages per-partition state. Builder API: `.emissionPolicy()`, `.stateStore()`, `.stateKeyResolver()`, `.outputProcessor()`, `.compactor()`, `.onFailure()`. Legacy `WindowPolicy` constructors unchanged. |
| `KeyedAccumulator<K, E>` | class | Groups events by key, emits each group on completion predicate or stale timeout. `collect()`, `drain(now)`, `drainAll()`, `keyExtractor()`. |
| `KeyedSummarisationRunner<K, IN, OUT>` | class | Grouped variant: per-key summarisation with independent failure recovery. `collect()`, `tick(now)`, `flush()`, `evictState(K)`. Implements `Tickable`. Detects `StatefulSummariser` and manages per-key state via `ConcurrentHashMap`. Builder API: `.stateStore()`, `.outputProcessor()`, `.compactor()`, `.onFailure()`. |
| `ContentSummariser<T, R>` | @FunctionalInterface | Higher-level SPI: `summarise(List<T>, @Nullable R previous) -> CompletionStage<R>`. Generified result type. `asSummariser()` bridges to `StatefulSummariser<T, R, R>`. |
| `TieredContentSummariser<T>` | class | Routes to one of three `ContentSummariser<T>` delegates (small/medium/large) based on item count thresholds. |
| `VerbatimContentSummariser<T>` | class | Renders each item as a bullet point using a `Function<T, String>` renderer. Prepends previous summary. Annotates with `tier=verbatim`. No LLM. |

### `io.casehub.agency.perception.llm`

| Class | Type | What it does |
|-------|------|-------------|
| `LlmContentSummariser<T>` | class | LLM-backed `ContentSummariser`. Uses `AgentProvider` with EDIT or APPEND prompt mode. Renders items via `Function<T, String>`, optional preamble. Annotates with `tier=synthesised`. |

### `io.casehub.agency.perception.observation`

Observation accumulator -- tiered, demand-driven rendering for LLM agent prompts.

| Class | Type | What it does |
|-------|------|-------------|
| `ObservationAccumulator<E>` | class | Thread-safe buffer. `collect(LevelEvent)`, `drainObservation(now) -> CompletionStage<ObservationResult>`. Tracks last drain timestamp. |
| `ObservationResult` | record | Drain output: `renderedText`, `chunks` (List<ObservationChunk>), `eventCount`, `timeSinceLastDrain`, `tier` (ObservationTier). Static: `empty(timeSinceLastDrain)`. |
| `TieredObservationRenderer<E>` | class | Three-tier renderer. Below verbatimThreshold: individual events. Between thresholds: grouped by key. Above: summarised via `Summariser`. `withHeaderFormatter()` for custom headers. |
| `PartitionedObservationService<E, K>` | class | Per-observer, per-partition accumulators. Events routed via `VisibilityPolicy`. `addObserver()`, `publishEvent()`, `drain(observerId, currentPartition, now) -> PartitionedDrain<K>`. Uses `ConcurrentHashMap`. |

### `io.casehub.agency.perception.observation.affordance`

Affordance grounding -- per-entity observation rendering for LLM agents.

| Class | Type | What it does |
|-------|------|-------------|
| `ObservableEntity` | record | Entity to observe: `id`, `displayName`, `description` (nullable), `affordances` (List<Affordance>) |
| `Affordance` | record | Action on an entity: `actionType`, `label` (nullable), `requiredItem` (nullable), `acceptsItems` (List<String>) |
| `ActionDescriptor` | record | Action type metadata: `actionType`, `description`, `parameterFormat` (nullable) |
| `ObservationSection` | sealed interface | Document structure: `EntityGroup(header, emptyMessage, entities)`, `TextBlock(header, content)`, `ItemList(header, emptyMessage, items)`. Static factories: `entities()`, `text()`, `items()`. |
| `AffordanceRenderer` | class | Renders `ObservableEntity` lists and `ObservationSection` trees into plain text. Methods: `renderEntities()`, `renderObservation()`, `renderActionVocabulary()`, `withHeaderFormatter()`. |
| `ResolutionTier` | enum | Rendering fidelity: `FULL`, `REDUCED`, `SUMMARY`. Used by `AnnotatedSection` for capability-driven observation filtering. |
| `AnnotatedSection` | record | Wraps `ObservationSection` with capability metadata: `requiredTags` (Set), `resolutionAlternatives` (Map<ResolutionTier, ObservationSection>), `interpretiveFrame` (nullable String). Implements `ObservationSection`. |
| `ObservationFilter` | interface | `@FunctionalInterface` SPI: `List<ObservationSection> filter(List<ObservationSection>, Set<String> agentTags)`. Pipeline stage for filtering/transforming observation sections. |
| `ObservationPipeline` | class | Ordered `ObservationFilter` composition. `apply(sections, agentTags)` runs all stages, then unwraps `AnnotatedSection` to base `ObservationSection`. Fail-closed: `AnnotatedSection` instances with non-empty `requiredTags` that were not processed by any filter stage are dropped (not unwrapped). |
| `PerceptionFilter` | class | Built-in `ObservationFilter`: visibility gating (drop sections whose `requiredTags` don't intersect `agentTags`) + resolution fallback (degrade to lower `ResolutionTier` on partial match). |

### `io.casehub.agency.core.yaml` (module: `casehub-agency-agentic-yaml`)

YAML surface for agentic orchestration patterns — makes all 8 pattern topologies YAML-expressible via typed spec records, strategy registries, and a pattern compiler.

The avatar speech types in the same package (`AvatarDefinition`, `TtsSpec`, `SttSpec`, `AvatarCompiler`, `CompiledAvatar`, `AvatarRecorder`, `AvatarConfigBean`, `AvatarConfigResource`, …) live in the separate module `casehub-agency-avatar-yaml`, which has no dependency on `casehub-agency` / `agency-core`. `casehub-agency-agentic-yaml` depends on it, so existing consumers are unaffected; speech-only apps (e.g. via `speech-deployment`) can depend on `casehub-agency-avatar-yaml` alone.

| Class | Type | What it does |
|-------|------|-------------|
| `PatternDefinition` | sealed interface | 9 topology subtypes (Supervisor, Debate, Loop, Parallel, Voting, Conditional, Sequence, Htn, Swarm) with shared concern fields (routing, termination, aggregation, activation, decomposition, failurePolicy, agents, judgment). Jackson `@JsonTypeInfo` discriminated. Swarm adds: `experience` (replay config), `coordinationModel`, `invocationPolicy`, `preFilterThreshold`. |
| `RoutingSpec` | sealed interface | 5 subtypes: FirstMatch (with optional guard expression), RoundRobin, Sequential, LlmSelected, SelectAll |
| `TerminationSpec` | sealed interface | 9 subtypes: MaxIterations, GoalReached, JudgeConvergence, AllAgreed, Supervisor, Contested, Convergence, SinglePass, AgentCount |
| `AggregationSpec` | sealed interface | 4 subtypes: PassThrough, CollectAll, MajorityVote, Auction |
| `AgentRefSpec` | sealed interface | 5 subtypes: Worker, Channel, Human, External, Composed (recursive — holds nested `PatternDefinition`) |
| `PatternCompiler` | class | `compile(PatternSpec) → ExecutionModel<T>`. Resolves spec records to live runtime objects via registries. Applies pattern-specific defaults. |
| `PatternDefinitionMapper` | class | Static `map(PatternDefinition) → PatternModel`. Maps all 9 YAML variants, 5 agent types, all strategy specs, and governance fields to canonical model records. |
| `AgencySchemaGenerator` | class | `generate(Class<?>) → JsonNode`. Produces JSON Schema from spec record sealed hierarchies via victools with Jackson-aligned discriminator names. |

### Canonical Pattern Model (`agency-core`)

All front ends (YAML, annotations, Java DSL) compile to a shared `PatternModel` hierarchy, which is then compiled to `ExecutionModel` via `PatternModelCompiler`. This eliminates per-front-end compilation bugs and guarantees structural equality: `mapper.map(yamlDef).equals(PatternModels.debate().build())`.

| Class | Type | What it does |
|-------|------|-------------|
| `PatternModel` | sealed interface | 9 record variants (Supervisor, Debate, Loop, Parallel, Voting, Conditional, Sequence, Htn, Swarm), each wrapping `SharedPatternConfig`. Framework-neutral — no Jackson, no CDI annotations. |
| `SharedPatternConfig` | record | 12 nullable fields shared by all patterns: name, description, routing, termination, aggregation, activation, decomposition, failurePolicy, task, agents, judgment, governance. |
| `AgentModel` | sealed interface | 5 record variants (Worker, Channel, Human, External, Composed). Declarative agent references resolved at execution time via `AgentResolver`. |
| `PatternModels` | class | Declarative builder DSL: `PatternModels.debate().agents(...).judge(...).maxRounds(5).build()`. Type-specific builders for each pattern. |
| `PatternModelCompiler` | class | `compile(PatternModel, AgentResolver) → ExecutionModel`. Single compilation path from canonical model to runtime model. Applies pattern-type defaults for routing, termination, and aggregation. |
| `PatternModelValidator` | class | `validate(PatternModel) → List<ValidationError>`. Structural validation (required fields, positive params) and optional resolution validation via `AgentResolver`. |
| `AgentResolver` | `@FunctionalInterface` | `AgentRef resolve(AgentModel agent)`. Bridges declarative agents to runtime refs. |

**Quick start — declare a pattern in YAML:**
```yaml
type: supervisor
routing:
  type: round-robin
termination:
  - type: max-iterations
    iterations: 10
agents:
  - type: worker
    name: analyst
  - type: worker
    name: reviewer
```

**Compile to ExecutionModel (via canonical model):**
```java
var mapper = new ObjectMapper(new YAMLFactory());
var def = mapper.readValue(yaml, PatternDefinition.class);
PatternModel model = PatternDefinitionMapper.map(def);
var compiler = new PatternModelCompiler(agentProvider);
ExecutionModel<?> em = compiler.compile(model, agentResolver);
```

**Or build from Java DSL:**
```java
PatternModel model = PatternModels.debate()
    .agents(AgentModel.worker("analyst"), AgentModel.worker("reviewer"))
    .judge(AgentModel.worker("arbiter"))
    .maxRounds(5)
    .build();
ExecutionModel<?> em = new PatternModelCompiler(null).compile(model, resolver);
```

**Or declare via annotations (auto-discovered by the Quarkus deployment extension):**
```java
interface IncidentTriage {
    @Supervisor(maxIterations = 15)
    @OversightGate(MyClassifier.class)
    String triage(
            @Agent(name = "triage", systemPrompt = "Triage the incident") AgentRef triageAgent,
            @Agent(name = "forensics", systemPrompt = "Analyse root cause") AgentRef forensicsAgent,
            String incidentReport);
}
```
The annotation deployment extension scans the Jandex index at build time, compiles each annotated method to `PatternModel` via `PatternDescriptorMapper`, and registers the resulting `ExecutionModel` as a named `@Singleton` synthetic bean. Governance annotations (`@OversightGate`, `@TrustRouted`, `@CbrRouted`, `@Attestation`) are validated in a separate build step.

### Pipeline Composition (avatar-yaml)

The `pipeline:` section in `avatar.yaml` lets you compose text-processing steps at three insertion points in the speech pipeline. Steps implement `TextFilter` from `connectors-voice-spi` and are resolved by name via `TextFilterRegistry`.

**Insertion points:**

| Point | Granularity | What steps see |
|-------|-------------|----------------|
| `post-stt` | Per-turn | Full STT transcription text |
| `post-llm` | Per-sentence | One sentence at a time (streaming) |
| `post-segmenter` | Per-segment | Individual segment text before TTS |

**YAML example — partial pipeline (coexists with `cleanup:`):**
```yaml
cleanup:
  max-destructiveness: 3    # drives default post-stt chain

pipeline:
  post-llm:
    - name: profanity-filter
      config:
        dictionary: custom-words
  post-segmenter:
    - name: emphasis-marker
```

When `pipeline:` is absent, the compiler uses `cleanup.max-destructiveness` to build the default post-STT chain (backward compatible). Each insertion point in `pipeline:` overrides only that position — undeclared positions use defaults.

**Registering custom filters:**

Custom steps implement `TextFilter` and are registered in a `TextFilterRegistry`:

```java
var registry = new TextFilterRegistry();
registry.register("profanity-filter", config -> new ProfanityFilter(
    (String) config.get("dictionary")));
```

Built-in filters (`filler-removal`, `casing`, `punctuation`, `grammar`) are pre-registered by `AvatarCompiler`.

**Key types:** `SpeechPipelineSpec`, `StepSpec` (spec records), `SpeechPipelineCompiler` (compilation), `CompiledSpeechPipeline` (runtime — three `FilterChain` instances), `FilterChain` (ordered text filter composition that preserves YAML insertion order), `TextFilterRegistry`/`TextFilterFactory` (name-based discovery).

### `io.casehub.agency.perception.narrative`

Decision narrative pipeline -- transforms platform decision signals into human-readable explanations of agent decisions. Two-level architecture: L1 heuristic accumulation (no LLM), L2 LLM synthesis with incremental state.

| Class | Type | What it does |
|-------|------|-------------|
| `DecisionSignal` | sealed interface | Signal from platform decision systems: `caseId()`, `stepName()`, `timestamp()`. 5 permits. |
| `RoutingDecision` | record | Agent routing signal: `selectedAgentId`, `strategyId`, `score`, `candidateIds`, `reason` |
| `CbrRetrieval` | record | CBR evidence signal: `retrievedCount`, `topSimilarity`, `topCaseOutcome`, `domain` |
| `TrustAssessment` | record | Trust evaluation signal: `agentId`, `trustScore`, `threshold`, `passed` |
| `DeliberationOutcome` | record | Deliberation result signal: `outcome`, `rounds`, `convergenceState`, `participantIds` |
| `StepOutcome` | record | Step completion signal: `status`, `workerId`, `errorMessage`, `elapsed` |
| `SignalDigest` | record | L1 intermediate: `signalType`, `summary`, `keyFacts` (Map), `confidence` |
| `StepDecisionSummary` | record | L1 output: `caseId`, `stepName`, `signals` (List<SignalDigest>), `from`, `to` |
| `DecisionNarrative` | record | L2 output: `caseId`, `stepNames`, `explanation`, `evidenceSources`, `confidence`, `producedAt` |
| `DecisionSignalSummariser` | class | L1 heuristic: exhaustive sealed `switch` flattening `DecisionSignal` variants into `SignalDigest`. Pure Java, no LLM. |
| `DecisionNarrativeSummariser` | @ApplicationScoped | L2 LLM-backed `ContentSummariser<StepDecisionSummary, DecisionNarrative>`. Template fallback on LLM failure. |
| `NarrativeSignalStrategy` | interface (SPI) | Observer-driven signal collection: `onStepOutcome(Object event)`. Domain repos implement. |
| `AbstractNarrativeSignalStrategy` | abstract class | Base class: `emit(DecisionSignal)` publishes to `EventStreamBus`, `onCaseClose(caseId)` evicts pipeline state. |
| `DecisionNarrativePipeline` | @ApplicationScoped | Factory: wires L1→L2 via `EventStreamBus`. `signalBus()`, `narrativeBus()`, `tick(now)`, `evictCaseState(caseId)`. |

### `io.casehub.agency.stigmergy.llm`

LLM-driven stigmergy interpretation — event-driven LLM layer that sits alongside the engine's tick loop (not inside it). Composes existing summarisation primitives (`ContentSummariser`, `SummarisationRunner`, `EventStreamBus`) via named templates. Agents use LLM reasoning to interpret full environment state and dispatch observations to pattern-matched handlers.

| Class | Type | What it does |
|-------|------|-------------|
| `LlmObservation` | record | LLM-facing observation: `patternId`, `confidence`, `evidence`, `derivedFrom`, `details`, `reasoning`. Defensive copies, validation. |
| `LlmObservationResponse` | record | LLM JSON response wrapper: `List<LlmObservation>` |
| `LlmRecommendation` | record | LLM-facing action recommendation: `actionType`, `parameters`, `justifyingPatternIds`, `confidence`, `reasoning` |
| `LlmActionResponse` | record | LLM JSON response wrapper: `List<LlmRecommendation>` |
| `LlmInvocationPolicy` | record | Caller-supplied latency thresholds: `expectedDuration`, `warnAfter`, `errorAfter`. Factory: `of()` |
| `RecommendedAction` | record | Wraps engine `RuleAction` with `justifyingPatternIds` and `confidence` for causal attribution |
| `LlmObservationResult` | record | Engine-facing observation batch result: parallel `observations` (engine) + `rawObservations` (LLM), batch metadata, `InvocationMetadata` |
| `ActionResult` | record | Engine-facing action result: `recommendedActions`, `confidence`, `reasoning`, `InvocationMetadata` |
| `InterpretationResult` | record | Combined observation + action result |
| `EnvironmentWriter` | interface (SPI) | Engine write-back: `storeObservations()`, `depositSignal()`, `writeContext()` |
| `ObservationHandler` | @FunctionalInterface | Pattern-matched handler: `handle(Observation, LlmObservation, ObservationHandlerContext)` |
| `ObservationHandlerContext` | final class | Handler dispatch context: `depositSignal()`, `writeContext()`, `storeObservation()` (accumulated), package-private `flushObservations()` |
| `ObservationDispatcher` | final class | Builder: `on(patternId)`, `onDerived()`, `onUnhandled()`. `dispatch()` topologically sorts by `derivedFrom`, routes to handlers by precedence, flushes observations. Cycle detection with fallback. |
| `EnvironmentWriteBackHandlers` | final class | Convenience handlers: `depositSignal(prefix)`, `storeObservation()`, `all()` |
| `ChangeGatedEmissionPolicy<E>` | final class | `EmissionPolicy` that gates on watched-key changes. Prefix matching (`risk.*`) and exact matching. Composes with delegate policy. Optional `maxBufferSize` forces emission when the buffer exceeds the bound. |
| `InFlightGate<E, R>` | final class | Concurrency guard: `summariser()` wraps `ContentSummariser`, `gating()` wraps `EmissionPolicy`. Suppresses emission while previous call in-flight. |
| `LlmResponseConverter` | final class | Static: `toObservations(LlmObservationResponse)`, `toRecommendedActions(LlmActionResponse)`. Converts LLM JSON to engine types. Drops unknown/invalid entries with warnings. |
| `LlmSummarisers` | final class | Factory: `observation()`, `combined()`, `action()` templates producing `ContentSummariser` implementations. `combined()` parses both observations and actions via `LlmCombinedResponse`. Graceful degradation on parse/agent errors. |
| `InterpretationBuilder<E>` | final class | Fluent builder: `create()`, `actionPrompt()`, `contextSupplier()`, `observationOnly()`, `combined()` |

### `io.casehub.agency.speech` (module: `casehub-agency-speech-api`)

Agency-side speech types — prompt assembly, the avatar cognition bridge, and the performance vocabulary. The audio SPIs (`SpeechToText`, `TextToSpeech`, `TranscriptionResult`, `SynthesisResult`, `PhonemeTiming`, `PhonemeAligner`, `LipSyncEnricher`) are in `casehub-connectors-voice-spi`, package `io.casehub.connectors.voice.spi`; this module depends on it.

| Class | Type | What it does |
|-------|------|-------------|
| `SpeechPromptAssembler` | @FunctionalInterface | `assemble(userMessage, history) → AssembledPrompt` (eidos-api). Prompt assembly SPI for speech sessions. |
| `ConversationTurn` | record | `role`, `content` — conversation history entry |
| `AvatarCognition` | interface | Extends `CognitiveLifecycle` (cognition-api) with speech-specific `wrapAssembler()`. speech-ws injects via `Instance<AvatarCognition>`. Cognitive lifecycle methods (`initialize`, `tick`, `evaluateProactive`, `recordInteraction`, `promptSections`) inherited from `CognitiveLifecycle`. |
| `Affect`, `MoodEntry`, `GestureEntry`, `PerformanceVocabulary` | types | Mood and gesture vocabulary the avatar can perform |
| `CorrectionHooks`, `TtsModelRegistry` | types | Correction hooks (a response listener and a vocabulary hint supplier) and the map of named TTS models |

### `io.casehub.agency.speech.ws` (module: `casehub-agency-speech-ws`)

The avatar WebSocket endpoint, `/ws/avatar`, and `GET /api/avatar/voices`. Depending on this module exposes both in your application. It exposes nothing else: the `/diag` endpoint that used to ship here makes a paid LLM call per request and now lives in `speech-demo`.

#### Securing `/ws/avatar`

A connection to `/ws/avatar` can spend LLM tokens, drive the speech services and enrol speakers, so decide who may open one.

**Authenticating connections.** Supply a `SpeechConnectionGuard` bean. The endpoint calls it with the handshake before it builds a session; a denied connection is closed with code 1008 and reaches nothing.

```java
@ApplicationScoped
public class SessionCookieGuard implements SpeechConnectionGuard {

    @Inject SessionStore sessions;

    @Override
    public Decision check(ConnectionRequest request) {
        String cookie = request.header("Cookie");      // header lookup ignores case
        return sessions.isValid(cookie)
                ? Decision.allow()
                : Decision.deny("no valid session");   // logged on the server, never sent to the client
    }
}
```

`ConnectionRequest` carries the request `path()`, the raw `query()` string and the handshake `headers()`. A guard that throws is treated as a refusal. Browsers cannot set an `Authorization` header on a WebSocket handshake, so browser clients usually authenticate with a session cookie or a short-lived token in the query string.

**The default is not authentication.** With no guard bean, `SameOriginConnectionGuard` is used. It refuses a browser handshake whose `Origin` is neither the `Host` that served the socket nor listed in `casehub.avatar.allowed-origins`. That stops another site's page from driving the avatar through a visitor's browser. It lets through any request without an `Origin` header, which means any non-browser client. It compares host and port only, not scheme, and it does not defend against DNS rebinding, where a hostile page's own hostname is made to resolve to your server. If the endpoint is reachable by clients you do not trust, supply a guard.

Exactly one guard bean is expected. If two are present the endpoint refuses every connection instead of quietly using the default.

Quarkus's own `HttpUpgradeCheck` beans and Quarkus Security annotations also apply to the endpoint and reject before the upgrade; they can be used alongside a guard.

**Limits on what a client may ask for.**

| Property | Default | Effect |
|----------|---------|--------|
| `casehub.avatar.allowed-origins` | unset | Extra browser origins the default guard accepts, for example `https://console.example.com`. Needed when a proxy rewrites `Host`, or the page is served from another origin. Ignored when you supply your own guard. |
| `casehub.avatar.allowed-llm-models` | unset | Models a client may select with `llmModel` on `start` and `text` messages. Unset means a client cannot select a model: every turn uses the server's configured one. A lone `*` lets a client select any model; it is meant for local demos where the model set varies by machine, not for deployed applications. |
| `casehub.avatar.min-sample-rate` | `8000` | Lowest capture sample rate, in Hz, accepted on `start`. |
| `casehub.avatar.max-sample-rate` | `48000` | Highest capture sample rate, in Hz, accepted on `start`. |

A `start` or `text` message that breaks a limit is answered with an `error` message and has no other effect: no speech-to-text stream is opened and no LLM call is made. It is not silently corrected. An empty `llmModel` means none was chosen and is always accepted. **Upgrading:** a client that sends a model name gets an error until that model is listed in `casehub.avatar.allowed-llm-models`. The bundled `avatar-component.mjs` sends the model selected in its picker, so an application that uses its picker must list those models.

A speaker name sent with `speakerIdentify` must be 1 to 64 letters, digits, spaces or `. ' -`, starting with a letter or digit. The name is stored in the application-wide `SpeakerRegistry` and written into the system prompt, so line breaks, markup and anything that could open or close a section of the prompt are refused. The rule bounds what a name can do; it does not stop a short sentence of plain words being offered as a name, and it does not stop one client enrolling a voice under a name another speaker already uses. Applications that need either guarantee should authenticate connections and decide who may enrol.

**Failed opens.** If setting up the session fails, the client receives an `error` message and the socket is closed with code 1011. The cause is logged on the server and not sent.

**The performance vocabulary.** `META-INF/resources/animations/avatar-performance.json` may omit any of its `clips`, `gestures` and `moods` sections; a missing section is empty. A gesture without a `tag` or a mood without a `name` is an error that names the entry (`gestures[3] has no 'tag'`), and connections are refused until the file is fixed.

### `io.casehub.agency.social.cognition` (module: `casehub-agency`)

Cognition bridge — adapts neocortex `CognitionCore` to the speech pipeline's `AvatarCognition` SPI. All prompt sections, orchestrators, and config defaults now live in `casehub-neocortex-cognition` (`io.casehub.neocortex.cognition.prompt`).

| Class | Type | What it does |
|-------|------|-------------|
| `CognitionAvatarAdapter` | class | `AvatarCognition` implementation. Delegates `promptSections()` to `CognitionCore`, wraps `SpeechPromptAssembler` with cognitive prompt enrichment via `CognitionRenderContext`. Integrates optional `CognitiveGoalOrchestrator` and `CognitiveEvolutionAdapter`. |

#### `io.casehub.agency.social.cognition.evolution`

Cognitive evolution ticker — wires the engine's `EvolutionTicker` into the cognitive agent's tick cycle. CURIOSITY drive modulates tick frequency; circuit breaker state feeds PAD mood signals.

| Class | Type | What it does |
|-------|------|-------------|
| `CognitiveEvolutionAdapter` | class | Composition root: queries `DriveOrchestrator` for CURIOSITY intensity, applies frequency modulation, calls `EvolutionTickBridge.tick()`, feeds circuit breaker signals to `MoodOrchestrator`. |
| `EvolutionTickBridge` | @FunctionalInterface | SPI: `TickTrace tick()`. Consumer binds `EvolutionTicker.tick()` at construction. |
| `CognitiveEvolutionConfig` | record | `curiosityFloor` (0.3), `curiosityFullEngage` (0.7), `circuitBreakerMoodEnabled` (true). `alwaysTick()` factory for testing. |
| `CircuitBreakerMoodMapper` | class | Maps `TickTrace` circuit breaker gate to `MoodSignal.DirectShift`. Tracks previous blocked state for recovery detection. |

**Quick start — avatar cognition:**
```java
// All prompt sections and cognitive orchestrators come from
// casehub-neocortex-cognition (provided dep in agency).
// Agency provides CognitionAvatarAdapter as the AvatarCognition bridge.
//
// speech-ws injects Instance<AvatarCognition> and wraps the base assembler.
// CognitionCore is built via CognitivePipelineBuilder (neocortex).
```

### Speech implementation (connectors repo)

The sherpa-onnx implementation of the speech SPIs is `casehub-connectors-voice-sherpa`, package `io.casehub.connectors.voice.sherpa`, in the connectors repo. The SPIs it implements (`SpeechToText`, `TextToSpeech`, `PhonemeAligner`, `LipSyncEnricher` and the rest) are `casehub-connectors-voice-spi`. See the connectors consumer guide.

### Protocol Playbooks (module: `casehub-agency`)

Standard playbook YAML files expressing qhorus built-in channel protocols. These are normal playbooks -- same format, same compiler, same executor -- that happen to evaluate channel dispatch events and emit advisories. They use counters for exact commitment tracking and guards for threshold enforcement.

**Location:** `agency-core/src/main/resources/playbook-templates/`

**Available playbooks:**

| Playbook | Source Protocol | Mechanism |
|----------|---------------|-----------|
| `request-response.playbook.yaml` | `RequestResponseProtocol` (qhorus) | Counter tracks open queries, warns at threshold |
| `task-completion.playbook.yaml` | `TaskCompletionProtocol` (qhorus) | Counter tracks open commands, warns at threshold + obligor check |
| `contribution-required.playbook.yaml` | `ContributionRequiredProtocol` (qhorus) | Counter tracks consecutive messages from same sender, resets on sender change |
| `round-robin.playbook.yaml` | `RoundRobinProtocol` (qhorus) | State tracks last participant sender, warns when rotation order violated |

**Playbook structure:**

Each protocol playbook is a multi-document YAML file:

- **Front-matter** (`playbook: "1.0"`, `name`) -- standard playbook envelope
- **`metadata` section** -- declares the playbook's role and pre-initializes resources:
  - `type: protocol` -- enables registry search, validation, and conformance checks
  - `config` -- configurable parameters with defaults and `policyOverrides` keys for per-channel customisation
  - `rules` -- concise specification of when advisories fire
- **Body** -- event-driven loop using `from:` + `loop: continuous`, `match` on event type, `counter-add`/`counter-get`/`counter-set` for tracking, `state-set` for sender tracking, `when` guards for threshold checks, advisory emission

**Creating a custom protocol:**

1. Copy a playbook to your project
2. Change the `name` in front-matter
3. Modify the event matching, counter logic, and advisory emission
4. Adjust `metadata.config` for your thresholds
5. Update `metadata.rules` to document the new behaviour

**Current status:**

Protocol playbooks execute as `ChannelProtocol` implementations via the playbook executor bridge (qhorus#497). The playbook primitives (counters, guards, pattern matching) are validated and working.

## Key Integration Patterns

**Behaviour to rely on:**

- **Judgment rejection is bounded by termination.** When a `JudgmentPhase` rejects an iteration, the driver retries only while the pattern's `TerminationCondition` returns `Continue`. Once termination says stop, the run ends as `ExecutionResult.Failed` carrying the judge's feedback; rejected work is never reported as `Completed`. A pattern that allows a single iteration therefore fails on its first rejection, so give a judged pattern enough iterations to retry.
- **Runner failures always reach `onFailure`.** `SummarisationRunner` and `KeyedSummarisationRunner` hand the batch to `onFailure` whether the summariser returns a failed stage or throws on the calling thread (as any `Summariser.ofSync` summariser does), and likewise when a compactor throws. The handler receives the compacted batch if compaction succeeded, otherwise the events as drained. In the keyed runner one failing group does not stop the others.
- **`SummarisationRunner` summarises per tenant.** A drained batch that mixes `tenancyId` values is split by tenant before compaction, state lookup and publication, so a summariser may be invoked more than once per tick and a custom `stateKeyResolver` sees one tenant's events at a time. Windowing is still shared: the count and age triggers run over all tenants' events together.
- **Undecodable WebSocket messages are answered, not fatal.** `SpeechSession.handleClientMessage(String)` decodes and dispatches one client text frame. Malformed JSON, an unknown `type`, a server-only type or a JSON `null` gets an `error` message and the session stays open.
- **`MemberCompletions`** (`orchestration.loop`) reads the `member-completed` observations of a decision loop as `AgentResult`s, accepting either an `AgentResult` or the engine's `SwarmCoordinationEvent.MemberCompleted`. Use it rather than casting the observation value.

**Summarisation Pattern A** (SummarisationRunner pipeline): sync heuristics, microsecond latency. Wire accumulator -> optional compactor -> summariser -> output bus. Use `flush()` at shutdown for unconditional drain. Builder API available for opt-in SPIs: `SummarisationRunner.builder(summariser, bus, level).emissionPolicy(...).stateStore(...).outputProcessor(...).build()`.

**Summarisation Pattern B** (direct EventAccumulator): async LLM dispatch, caller manages the accumulator lifecycle.

**Summarisation Pattern C** (TieredContentSummariser): volume-adaptive summarisation -- verbatim for small batches, grouped for medium, LLM-synthesised for large.

**Summarisation Pattern D** (Decision narrative pipeline): `DecisionNarrativePipeline` wires a two-level `KeyedSummarisationRunner` chain -- L1 groups raw `DecisionSignal` events by step (heuristic, no LLM), L2 groups step summaries by case and synthesises `DecisionNarrative` via LLM with incremental state. Domain repos implement `NarrativeSignalStrategy` to feed platform signals. `evictCaseState()` on case close.

**Summarisation Pattern E** (Identity narrative pipeline): `NarrativePipeline` wires `ReflectionEventAdapter` (pull-to-push bridge from `ReflectionQueryStore`) → `SummarisationRunner` (with `NarrativeEmissionPolicy`, `CbrStateStore`, `NarrativeOutputProcessor`, `NarrativeContentSummariser.asSummariser()`). `tick(agentId, tenantId)` drives the full cycle. `NarrativeOrchestrator` reads results independently from `NarrativeStore`.

**Channel bridges**: `ChannelEventAdapter` (channel -> event bus) and `ChannelEventPublisher` (event bus -> channel) provide bidirectional integration between qhorus channels and the summarisation pipeline.

**Channel summary hook**: `ChannelSummariser` bridges `ContentSummariser<Message>` into qhorus's `SummaryUpdateHook`. Default: `HeuristicMessageSummariser`. Replace with an `@ApplicationScoped ContentSummariser<Message>` for LLM-powered summaries (see `LlmContentSummariser`).

**Observation pipeline**: `ObservationAccumulator` -> `TieredObservationRenderer` for demand-driven agent context. `PartitionedObservationService` for multi-observer scenarios.

**Pattern DSL**: `Patterns.supervisor().agents(a, b, c).task("route claim").execute(state)` for quick multi-agent setups. HTN pattern via `Patterns.htn().rootTask(compound(...)).execute(state)`. Swarm pattern via `Patterns.swarm().agentProvider(provider).experienceConfig(config).build()` — LLM-driven team formation with experience replay, collective reasoning, and adaptive coordination.

**Multi-swarm coordination**: `MultiSwarmTopology.builder().registry(registry).weightedScoring(0.5, 0.6).consistencyChecker(new DomainConsistencyChecker()).build()` — coordinates across multiple swarm instances via a tiered protocol: L0 rule-based signal routing (`CoordinationBus`), L1 relevance scoring (`RelevanceScorer`/`EscalationGate`), and L2 AGM belief revision conflict detection (`BeliefSet<SwarmConclusion>`). Two scoring strategies: `.weightedScoring()` (default, with online learning) or `.bjtScoring()` (Bayesian junction tree, models conditional independence effects). Both are generalised -- no per-domain training needed. The four input features (capability overlap, domain match, signal strength, history) are structural properties of the inter-swarm relationship, not domain knowledge. Optional L3 LLM mediation via `agentProvider()`. YAML surface via `TopologySpec.MultiSwarm`.

**Consistency checker convention**: `DomainConsistencyChecker` detects contradictions via structural negation in `entity:state` format (e.g. `"node-7:healthy"` vs `"node-7:degraded"`). Domains using different conclusion formats should implement their own `ConsistencyChecker<SwarmConclusion>` and pass it to `.consistencyChecker()` on the builder.

## Configuration

Agency includes four Quarkus deployment extensions (`annotations-deployment`, `agentic-yaml-deployment`, `summarisation-yaml-deployment`, `speech-deployment`) with `quarkus-extension.properties`. Each extension registers a `FeatureBuildItem` and discovers resources automatically at build time. The annotation extension scans the Jandex index for `@Supervisor`, `@Debate`, `@Voting` etc. and compiles them to `ExecutionModel` synthetic beans via `PatternModelCompiler`.

**CDI indexing:** `casehub-agency` is Jandex-indexed — Quarkus discovers `AgencyBeans` producers automatically. `casehub-agency-core` is NOT indexed (framework-neutral). Consumers that need agency-core's CDI beans must opt in:
```properties
quarkus.index-dependency.casehub-agency-core.group-id=io.casehub
quarkus.index-dependency.casehub-agency-core.artifact-id=casehub-agency-core
```
Consumers that only use agency's pure types (records, sealed interfaces, plain classes) need no configuration.

**CDI ambiguity:** `AgencyBeans` and `EngineAdapterBeans` fail fast on ambiguous CDI resolution. If a consumer provides a bean that clashes with an `@DefaultBean` producer, the deployment fails immediately with `IllegalStateException` naming the ambiguous type. Use `@DefaultBean` or explicit qualifiers to resolve.

**Spring overrides:** `AgencyAutoConfiguration` keys `@ConditionalOnMissingBean` on SPI interfaces (e.g. `CbrOutcomeWeights.class`), not concrete default types. Consumer beans that implement the SPI interface override the default without ambiguity.

**Social cognition:** Config types, prompt sections, default bean producers, situational context SPIs (`SubjectResolver`, `InteractionMapper`, `NormFilter`), `CognitiveAttentionMediator`, and `GoalProposalOrchestrator` now live in `casehub-neocortex-cognition`. Agency retains only the `CognitionAvatarAdapter` bridge (see `io.casehub.agency.social.cognition` above) and the cognitive evolution ticker.

**Payload normalization:** `CloudEventIngestionAdapter` accepts an optional `Function<E, E>` normalizer (5th constructor parameter) applied after deserialization before publishing. Use when mixed CloudEvent types have different map shapes to ensure all expected keys are present.

**Decision signal:** `ModelSelection` is the 6th `DecisionSignal` permit — carries `modelId`, `modelTier`, `capabilityName`, `vendor`, `displayName` for model selection narratives.

## Boundary Rules

- Does NOT provide generic utilities (backoff, rate limiters) -- those belong in platform
- Does NOT do pure SPI unifications -- those stay in the API module that owns the lifecycle
- Does NOT contain domain-specific logic that happens to be duplicated but lacks AI or foundational integration
- Does NOT own trust score computation -- that is ledger
- Does NOT own classical routing strategy execution -- that is engine
- Does NOT own policy configuration SPIs -- `TrustRoutingPolicyProvider` is in engine-api
- Does NOT own oversight gate lifecycle or risk classification -- those are in engine-api and openclaw

## Recent Additions

**PatternProjectionProvider SPI** (engine#1436) — implemented in `engine-adapter-core`. Provides pattern-aware view projections for case plan items without cross-level dependency from engine to agency. The SPI lives in engine-api; the agency implementation in engine-adapter-core.

**IntentNormaliser integration** (agency#610, in-progress) — namespace bindings and TurnExecutor hook for platform's IntentNormaliser. Will enable natural language command interpretation within agentic orchestration patterns.

**DriveConfigSpec** — YAML-configurable drive parameters (`smoothingAlpha`) for social cognition drive modulation.

## Dependencies

**Compile:** `casehub-qhorus-api`, `casehub-work-api`, `casehub-engine-api`, `casehub-eidos-api`, `casehub-worker-api`, `org.jspecify:jspecify`

**Provided:** `io.smallrye.reactive:mutiny`, `casehub-platform-agent-api`, `casehub-platform-api`, `casehub-engine-ledger`, `casehub-ledger-api`, `casehub-neocortex-memory-api`, `casehub-neocortex-rag-api`, `io.opentelemetry:opentelemetry-api`

**Test:** `casehub-qhorus`, `casehub-qhorus-testing`, `casehub-engine`, `casehub-engine-testing`, `quarkus-junit`, `assertj`, `mockito`, `awaitility`, `io.opentelemetry:opentelemetry-sdk-testing`
