/*
 * Copyright 2026-Present The Case Hub Authors
 * Licensed under the Apache License, Version 2.0.
 */
package io.casehub.engine.agentic.judgment;

import io.casehub.platform.agent.AgentProvider;
import io.casehub.platform.agent.AgentSessionConfig;

import java.time.Duration;

final class AgentText {
  private static final Duration TIMEOUT = Duration.ofSeconds(120);

    static String invoke(AgentProvider provider, String systemPrompt, String prompt) {
        var config = AgentSessionConfig.of(systemPrompt, prompt, TIMEOUT);
        var result = io.casehub.agency.core.invoke.StructuredAgentInvoker.invokeText(provider, config);
        if (result instanceof io.casehub.agency.core.invoke.StructuredAgentInvoker.InvocationResult.Success<String> s) {
            return s.value();
        }
        if (result instanceof io.casehub.agency.core.invoke.StructuredAgentInvoker.InvocationResult.AgentError<String> e) {
            throw new IllegalStateException("Agent invocation failed: " + e.reason());
        }
        throw new IllegalStateException("Agent invocation failed");
    }
}
