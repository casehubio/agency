/*
 * Copyright 2026-Present The Case Hub Authors
 * Licensed under the Apache License, Version 2.0.
 */
package io.casehub.engine.agentic.judgment;

final class AgentText {

    static String invoke(dev.langchain4j.model.chat.ChatModel chatModel, String systemPrompt, String prompt) {
        var result = io.casehub.agency.core.invoke.StructuredAgentInvoker.invokeText(chatModel, systemPrompt, prompt);
        if (result instanceof io.casehub.agency.core.invoke.StructuredAgentInvoker.InvocationResult.Success<String> s) {
            return s.value();
        }
        if (result instanceof io.casehub.agency.core.invoke.StructuredAgentInvoker.InvocationResult.AgentError<String> e) {
            throw new IllegalStateException("Agent invocation failed: " + e.reason());
        }
        throw new IllegalStateException("Agent invocation failed");
    }
}
