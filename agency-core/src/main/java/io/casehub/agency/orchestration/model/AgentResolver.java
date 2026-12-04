package io.casehub.agency.orchestration.model;

import io.casehub.agency.core.AgentRef;

@FunctionalInterface
public interface AgentResolver {
    AgentRef resolve(AgentModel agent);
}
