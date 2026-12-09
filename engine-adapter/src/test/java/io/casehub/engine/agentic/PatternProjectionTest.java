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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.casehub.agency.agentic.yaml.spec.AgentRefSpec;
import io.casehub.agency.agentic.yaml.spec.BranchSpec;
import io.casehub.agency.agentic.yaml.spec.GovernanceSpec;
import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import io.casehub.agency.agentic.yaml.spec.RoutingSpec;
import io.casehub.agency.agentic.yaml.spec.TaskNodeSpec;
import io.casehub.api.model.CaseDefinition;
import io.casehub.api.view.DeliberationPatternView;
import io.casehub.api.view.OrchestrationPatternView;
import io.casehub.api.view.PatternView;
import io.casehub.engine.rest.service.PatternProjectionProvider;
import io.casehub.worker.api.Worker;
import io.casehub.worker.api.WorkerFunction;
import java.util.List;
import org.junit.jupiter.api.Test;

class PatternProjectionTest {

  private final PatternProjection projection = new PatternProjection();

  @Test
  void implementsPatternProjectionProvider() {
    assertInstanceOf(PatternProjectionProvider.class, projection);
  }

  @Test
  void project_supervisorPattern_orchestrationCategory() {
    var pd =
        new PatternDefinition.Supervisor(
            "kyc-supervisor",
            "Routes tasks to specialists",
            new RoutingSpec.LlmSelected(),
            null,
            null,
            null,
            null,
            null,
            "Verify identity",
            List.of(new AgentRefSpec.Worker("id-verifier", "Verifies IDs", null, null)),
            null,
            null);
    var def = definitionWithPattern(pd);

    List<PatternView> views = projection.project(def);

    assertEquals(1, views.size());
    assertInstanceOf(OrchestrationPatternView.class, views.get(0));
    OrchestrationPatternView v = (OrchestrationPatternView) views.get(0);
    assertEquals("orchestration", v.category());
    assertEquals("supervisor", v.type());
    assertEquals("kyc-supervisor", v.name());
    assertNotNull(v.routing());
    assertEquals("llm-selected", v.routing().type());
    assertEquals(1, v.agents().size());
    assertEquals("id-verifier", v.agents().get(0).name());
    assertEquals("worker", v.agents().get(0).type());
  }

  @Test
  void project_debatePattern_deliberationCategory() {
    var judge = new AgentRefSpec.Worker("judge-agent", "The judge", null, null);
    var pd =
        new PatternDefinition.Debate(
            "risk-debate",
            "Risk assessment debate",
            null,
            null,
            null,
            null,
            null,
            null,
            "Assess risk",
            List.of(new AgentRefSpec.Worker("a1", null, null, null)),
            null,
            null,
            judge,
            3);
    var def = definitionWithPattern(pd);

    List<PatternView> views = projection.project(def);

    assertInstanceOf(DeliberationPatternView.class, views.get(0));
    DeliberationPatternView v = (DeliberationPatternView) views.get(0);
    assertEquals("deliberation", v.category());
    assertEquals("debate", v.type());
    assertEquals(3, v.maxRounds());
    assertNotNull(v.judge());
    assertEquals("judge-agent", v.judge().name());
  }

  @Test
  void project_loopPattern_carriesMaxIterations() {
    var pd =
        new PatternDefinition.Loop(
            "retry-loop",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(new AgentRefSpec.Worker("a1", null, null, null)),
            null,
            null,
            5,
            "$.done == true");
    var def = definitionWithPattern(pd);

    List<PatternView> views = projection.project(def);

    var v = (OrchestrationPatternView) views.get(0);
    assertEquals("orchestration", v.category());
    assertEquals("loop", v.type());
    assertEquals(5, v.maxIterations());
    assertEquals("$.done == true", v.exitCondition());
  }

  @Test
  void project_conditionalPattern_carriesBranches() {
    var pd =
        new PatternDefinition.Conditional(
            "route-by-type",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(),
            null,
            null,
            List.of(
                new BranchSpec(
                    "$.type == 'urgent'",
                    new AgentRefSpec.Worker("urgent-handler", null, null, null),
                    "Handle urgent")));
    var def = definitionWithPattern(pd);

    List<PatternView> views = projection.project(def);

    var v = (OrchestrationPatternView) views.get(0);
    assertEquals("orchestration", v.category());
    assertEquals("conditional", v.type());
    assertNotNull(v.branches());
    assertEquals(1, v.branches().size());
    assertEquals("$.type == 'urgent'", v.branches().get(0).condition());
    assertEquals("urgent-handler", v.branches().get(0).agent().name());
  }

  @Test
  void project_workerWithoutPattern_skipped() {
    var def =
        CaseDefinition.builder()
            .namespace("ns")
            .name("test")
            .version("1.0")
            .worker(
                Worker.builder()
                    .name("plain")
                    .capabilityName("c")
                    .function(WorkerFunction.NONE)
                    .build())
            .build();

    List<PatternView> views = projection.project(def);

    assertTrue(views.isEmpty());
  }

  @Test
  void project_nullWorkers_emptyList() {
    var def = CaseDefinition.builder().namespace("ns").name("test").version("1.0").build();

    List<PatternView> views = projection.project(def);

    assertTrue(views.isEmpty());
  }

  @Test
  void project_multipleWorkers_onlyPatternsReturned() {
    var pd =
        new PatternDefinition.Sequence(
            "seq",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(new AgentRefSpec.Worker("a1", null, null, null)),
            null,
            null);
    var pwf = new PatternWorkerFunction(null, null, false, null, null, null, pd);
    var def =
        CaseDefinition.builder()
            .namespace("ns")
            .name("test")
            .version("1.0")
            .worker(
                Worker.builder().name("pattern-worker").capabilityName("c").function(pwf).build())
            .worker(
                Worker.builder()
                    .name("plain-worker")
                    .capabilityName("d")
                    .function(WorkerFunction.NONE)
                    .build())
            .build();

    List<PatternView> views = projection.project(def);

    assertEquals(1, views.size());
    assertEquals("sequence", views.get(0).type());
  }

  @Test
  void project_htnPattern_recursiveTaskNodeMapping() {
    var leaf1 = new TaskNodeSpec.Primitive("verify-id", "id-checker", "Checks IDs");
    var leaf2 = new TaskNodeSpec.Primitive("verify-address", "addr-checker", "Checks addresses");
    var compound = new TaskNodeSpec.Compound("kyc-check", List.of(leaf1, leaf2));

    var pd =
        new PatternDefinition.Htn(
            "kyc-htn",
            "HTN for KYC",
            null,
            null,
            null,
            null,
            null,
            null,
            "Run KYC",
            List.of(new AgentRefSpec.Worker("a1", null, null, null)),
            null,
            null,
            compound);
    var def = definitionWithPattern(pd);

    List<PatternView> views = projection.project(def);

    var v = (OrchestrationPatternView) views.get(0);
    assertEquals("orchestration", v.category());
    assertEquals("htn", v.type());
    assertNotNull(v.rootTask());
    assertEquals("kyc-check", v.rootTask().name());
    assertEquals("compound", v.rootTask().type());
    assertEquals(2, v.rootTask().subtasks().size());
    assertEquals("verify-id", v.rootTask().subtasks().get(0).name());
    assertEquals("primitive", v.rootTask().subtasks().get(0).type());
    assertEquals("verify-address", v.rootTask().subtasks().get(1).name());
    assertEquals("primitive", v.rootTask().subtasks().get(1).type());
  }

  @Test
  void project_allAgentSubtypes_mappedCorrectly() {
    var inner =
        new PatternDefinition.Sequence(
            "inner-seq",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(new AgentRefSpec.Worker("nested-a", null, null, null)),
            null,
            null);
    List<AgentRefSpec> agents =
        List.of(
            new AgentRefSpec.Worker("w1", "A worker", null, null),
            new AgentRefSpec.Human("h1", "A human", null, null),
            new AgentRefSpec.External("e1", "An external", null, null),
            new AgentRefSpec.Channel("ch1", "slack-general", "A channel", null, null),
            new AgentRefSpec.Composed("comp1", "A composed", null, null, inner));
    var pd =
        new PatternDefinition.Sequence(
            "agent-types-test", null, null, null, null, null, null, null, null, agents, null, null);
    var def = definitionWithPattern(pd);

    List<PatternView> views = projection.project(def);

    var v = (OrchestrationPatternView) views.get(0);
    assertEquals(5, v.agents().size());

    assertEquals("worker", v.agents().get(0).type());
    assertEquals("w1", v.agents().get(0).name());

    assertEquals("human", v.agents().get(1).type());
    assertEquals("h1", v.agents().get(1).name());

    assertEquals("external", v.agents().get(2).type());
    assertEquals("e1", v.agents().get(2).name());

    assertEquals("channel", v.agents().get(3).type());
    assertEquals("ch1", v.agents().get(3).name());
    assertEquals("slack-general", v.agents().get(3).channelId());

    assertEquals("composed", v.agents().get(4).type());
    assertEquals("comp1", v.agents().get(4).name());
    assertNotNull(v.agents().get(4).pattern());
    assertInstanceOf(OrchestrationPatternView.class, v.agents().get(4).pattern());
    assertEquals("sequence", v.agents().get(4).pattern().type());
  }

  @Test
  void project_governanceDetail_carriesAllComponents() {
    var governance =
        new GovernanceSpec(
            new GovernanceSpec.OversightSpec(
                "risk-classifier", true, List.of("managers", "auditors")),
            new GovernanceSpec.TrustRoutingSpec(0.85, 10, 0.05, 0.3),
            new GovernanceSpec.CbrRoutingSpec(1.0, 0.5, -0.5, -1.0),
            new GovernanceSpec.AttestationSpec("compliance-observer", "pii-handling"));
    var pd =
        new PatternDefinition.Supervisor(
            "governed-supervisor",
            "With governance",
            null,
            null,
            null,
            null,
            null,
            null,
            "Governed task",
            List.of(new AgentRefSpec.Worker("a1", null, null, null)),
            null,
            governance);
    var def = definitionWithPattern(pd);

    List<PatternView> views = projection.project(def);

    var v = (OrchestrationPatternView) views.get(0);
    assertNotNull(v.governance());

    assertNotNull(v.governance().oversight());
    assertEquals("risk-classifier", v.governance().oversight().classifier());
    assertEquals(true, v.governance().oversight().reversible());
    assertEquals(List.of("managers", "auditors"), v.governance().oversight().candidateGroups());

    assertNotNull(v.governance().trustRouting());
    assertEquals(0.85, v.governance().trustRouting().threshold());
    assertEquals(10, v.governance().trustRouting().minimumObservations());
    assertEquals(0.05, v.governance().trustRouting().borderlineMargin());
    assertEquals(0.3, v.governance().trustRouting().blendFactor());

    assertNotNull(v.governance().attestation());
    assertEquals("compliance-observer", v.governance().attestation().observer());
    assertEquals("pii-handling", v.governance().attestation().capabilityTag());

    assertNotNull(v.governance().cbrRouting());
    assertEquals(1.0, v.governance().cbrRouting().successWeight());
    assertEquals(0.5, v.governance().cbrRouting().gateExpiredWeight());
    assertEquals(-0.5, v.governance().cbrRouting().gateRejectedWeight());
    assertEquals(-1.0, v.governance().cbrRouting().failureWeight());
  }

  private CaseDefinition definitionWithPattern(PatternDefinition pd) {
    var pwf = new PatternWorkerFunction(null, null, false, null, null, null, pd);
    return CaseDefinition.builder()
        .namespace("ns")
        .name("test")
        .version("1.0")
        .worker(Worker.builder().name("w").capabilityName("c").function(pwf).build())
        .build();
  }
}
