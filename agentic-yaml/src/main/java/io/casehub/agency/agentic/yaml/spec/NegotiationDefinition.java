package io.casehub.agency.agentic.yaml.spec;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Set;

public record NegotiationDefinition(
        Set<String> parties,
        AcceptancePolicySpec acceptance,
        @Nullable List<TerminationSpec> termination
) {}
