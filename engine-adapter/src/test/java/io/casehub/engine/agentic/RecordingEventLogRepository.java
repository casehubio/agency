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

import io.casehub.api.model.event.CaseHubEventType;
import io.casehub.engine.common.internal.history.EventLog;
import io.casehub.engine.persistence.memory.InMemoryEventLogRepository;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-memory event log that also keeps an append-only history of everything written.
 *
 * <p>Pattern checkpoints are deleted when a pattern reaches terminal completion, so tests
 * that need to prove checkpoints were written during execution read this history instead
 * of the (already cleaned-up) store.
 */
public class RecordingEventLogRepository extends InMemoryEventLogRepository {

  private final List<EventLog> appended = new CopyOnWriteArrayList<>();

  @Override
  public void append(EventLog eventLog, String tenancyId) {
    super.append(eventLog, tenancyId);
    appended.add(eventLog);
  }

  @Override
  public Long appendAndReturnId(EventLog eventLog, String tenancyId) {
    Long id = super.appendAndReturnId(eventLog, tenancyId);
    appended.add(eventLog);
    return id;
  }

  /** Every event of the given type ever appended for this case and worker, in order. */
  public List<EventLog> appendedHistory(UUID caseId, String workerId, CaseHubEventType type) {
    return appended.stream()
        .filter(e -> caseId.equals(e.getCaseId()))
        .filter(e -> workerId.equals(e.getWorkerId()))
        .filter(e -> e.getEventType() == type)
        .toList();
  }
}
