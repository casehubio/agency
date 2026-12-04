package io.casehub.agency.orchestration.topology;

import io.casehub.api.model.coordination.SwarmCoordinationEvent;

public interface SwarmAwareTopology extends CoordinationTopology {

    @Override
    SwarmAwareRuntime configure(TopologyContext context);
}
