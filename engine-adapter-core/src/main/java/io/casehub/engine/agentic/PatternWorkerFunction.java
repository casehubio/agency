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

import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.casehub.agency.orchestration.execution.PatternType;
import io.casehub.engine.agentic.judgment.PatternJudgmentConfig;
import io.casehub.engine.plan.PlanningConstraints;
import io.casehub.engine.plan.TaskNode;
import io.casehub.worker.api.WorkerFunction;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public record PatternWorkerFunction(
    ExecutionModel<?> model,
    PatternType patternType,
    boolean checkpointingEnabled,
    PlanningConstraints planningConstraints,
    TaskNode<?> rootTask,
    @Nullable PatternJudgmentConfig judgmentConfig,
    @Nullable PatternDefinition patternDefinition)
    implements WorkerFunction<Map, Map> {

  public PatternWorkerFunction(
      ExecutionModel<?> model, PatternType patternType, boolean checkpointingEnabled) {
    this(model, patternType, checkpointingEnabled, null, null, null, null);
  }

  public PatternWorkerFunction(
      ExecutionModel<?> model,
      PatternType patternType,
      boolean checkpointingEnabled,
      PlanningConstraints planningConstraints) {
    this(model, patternType, checkpointingEnabled, planningConstraints, null, null, null);
  }

  public PatternWorkerFunction(
      ExecutionModel<?> model,
      PatternType patternType,
      boolean checkpointingEnabled,
      PlanningConstraints planningConstraints,
      TaskNode<?> rootTask) {
    this(model, patternType, checkpointingEnabled, planningConstraints, rootTask, null, null);
  }

  @Override
  public Class<Map> inputType() {
    return Map.class;
  }

  @Override
  public Class<Map> outputType() {
    return Map.class;
  }
}
