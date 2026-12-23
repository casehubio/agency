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
package io.casehub.agency.core.invoke;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.jspecify.annotations.Nullable;

public final class StructuredAgentInvoker {

    private static final ObjectMapper MAPPER = new ObjectMapper()
                                                       .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private StructuredAgentInvoker() {}

    public static InvocationResult<String> invokeText(ChatModel chatModel,
                                                      String systemPrompt,
                                                      String userPrompt) {
        try {
            var messages = new java.util.ArrayList<ChatMessage>();
            if (systemPrompt != null && !systemPrompt.isBlank()) {
                messages.add(SystemMessage.from(systemPrompt));
            }
            messages.add(UserMessage.from(userPrompt));

            long start = System.nanoTime();
            ChatResponse response = chatModel.chat(ChatRequest.builder()
                                                              .messages(messages)
                                                              .build());
            long durationMs = (System.nanoTime() - start) / 1_000_000;

            var tokenUsage   = response.tokenUsage();
            int inputTokens  = tokenUsage != null && tokenUsage.inputTokenCount() != null ? tokenUsage.inputTokenCount() : 0;
            int outputTokens = tokenUsage != null && tokenUsage.outputTokenCount() != null ? tokenUsage.outputTokenCount() : 0;
            var meta         = new InvocationMetadata(inputTokens, outputTokens, 0, 0, 0, null, durationMs, durationMs);

            String text = response.aiMessage().text();
            if (text == null || text.isBlank()) {
                return new InvocationResult.AgentError<>("Empty response", meta);
            }

            return new InvocationResult.Success<>(text, meta);
        } catch (Exception e) {
            return new InvocationResult.AgentError<>(e.getMessage());
        }
    }

    @Deprecated(forRemoval = true)
    public static InvocationResult<String> invokeText(io.casehub.platform.agent.AgentProvider provider,
                                                      io.casehub.platform.agent.AgentSessionConfig config) {
        try {
            var textBuilder = new StringBuilder();
            var metadata    = new InvocationMetadata[1];
            var errorFlag   = new boolean[1];

            provider.invoke(config)
                    .subscribe().asStream()
                    .forEach(event -> {
                        if (event instanceof io.casehub.platform.agent.AgentEvent.TextDelta td) {
                            textBuilder.append(td.text());
                        } else if (event instanceof io.casehub.platform.agent.AgentEvent.InvocationComplete ic) {
                            metadata[0]  = new InvocationMetadata(
                                    ic.inputTokens(), ic.outputTokens(), ic.thinkingTokens(),
                                    ic.cacheReadTokens(), ic.cacheWriteTokens(),
                                    ic.totalCostUsd(), ic.durationMs(), ic.apiDurationMs());
                            errorFlag[0] = ic.isError();
                        }
                    });

            var meta = metadata[0] != null ? metadata[0] : InvocationMetadata.EMPTY;

            if (errorFlag[0]) {
                var text = textBuilder.toString();
                return new InvocationResult.AgentError<>(
                        "LLM invocation error" + (text.isBlank() ? "" : ": " + text), meta);
            }

            var text = textBuilder.toString();
            if (text.isBlank()) {
                return new InvocationResult.AgentError<>("Empty response", meta);
            }

            return new InvocationResult.Success<>(text, meta);
        } catch (Exception e) {
            return new InvocationResult.AgentError<>(e.getMessage());
        }
    }


    public static <T> InvocationResult<T> invoke(ChatModel chatModel,
                                                 String systemPrompt,
                                                 String userPrompt,
                                                 Class<T> responseType) {
        var textResult = invokeText(chatModel, systemPrompt, userPrompt);
        if (textResult instanceof InvocationResult.AgentError<String> err) {
            return new InvocationResult.AgentError<>(err.reason(), err.metadata());
        }

        var success = (InvocationResult.Success<String>) textResult;
        var raw     = success.value();
        var cleaned = stripFences(raw);
        var json    = extractJson(cleaned);

        try {
            T parsed = MAPPER.readValue(json, responseType);
            return new InvocationResult.Success<>(parsed, success.metadata());
        } catch (Exception e) {
            return new InvocationResult.ParseError<>(raw, e.getMessage(), success.metadata());
        }
    }

    @Deprecated(forRemoval = true)
    public static <T> InvocationResult<T> invoke(io.casehub.platform.agent.AgentProvider provider,
                                                 io.casehub.platform.agent.AgentSessionConfig config,
                                                 Class<T> responseType) {
        var textResult = invokeText(provider, config);
        if (textResult instanceof InvocationResult.AgentError<String> err) {
            return new InvocationResult.AgentError<>(err.reason(), err.metadata());
        }
        var success = (InvocationResult.Success<String>) textResult;
        var raw     = success.value();
        var cleaned = stripFences(raw);
        var json    = extractJson(cleaned);
        try {
            T parsed = MAPPER.readValue(json, responseType);
            return new InvocationResult.Success<>(parsed, success.metadata());
        } catch (Exception e) {
            return new InvocationResult.ParseError<>(raw, e.getMessage(), success.metadata());
        }
    }


    public static InvocationResult<JsonNode> invokeRaw(ChatModel chatModel,
                                                       String systemPrompt,
                                                       String userPrompt) {
        var textResult = invokeText(chatModel, systemPrompt, userPrompt);
        if (textResult instanceof InvocationResult.AgentError<String> err) {
            return new InvocationResult.AgentError<>(err.reason(), err.metadata());
        }

        var success = (InvocationResult.Success<String>) textResult;
        var raw     = success.value();
        var cleaned = stripFences(raw);
        var json    = extractJson(cleaned);

        try {
            JsonNode node = MAPPER.readTree(json);
            return new InvocationResult.Success<>(node, success.metadata());
        } catch (Exception e) {
            return new InvocationResult.ParseError<>(raw, e.getMessage(), success.metadata());
        }
    }

    @Deprecated(forRemoval = true)
    public static InvocationResult<com.fasterxml.jackson.databind.JsonNode> invokeRaw(
            io.casehub.platform.agent.AgentProvider provider,
            io.casehub.platform.agent.AgentSessionConfig config) {
        var textResult = invokeText(provider, config);
        if (textResult instanceof InvocationResult.AgentError<String> err) {
            return new InvocationResult.AgentError<>(err.reason(), err.metadata());
        }
        var success = (InvocationResult.Success<String>) textResult;
        var raw     = success.value();
        var cleaned = stripFences(raw);
        var json    = extractJson(cleaned);
        try {
            com.fasterxml.jackson.databind.JsonNode node = MAPPER.readTree(json);
            return new InvocationResult.Success<>(node, success.metadata());
        } catch (Exception e) {
            return new InvocationResult.ParseError<>(raw, e.getMessage(), success.metadata());
        }
    }


    public static @Nullable String stripFences(@Nullable String text) {
        if (text == null || text.isBlank()) {return text;}
        var trimmed = text.trim();
        if (!trimmed.startsWith("```")) {return text;}

        int firstNewline = trimmed.indexOf('\n');
        int lastFence    = trimmed.lastIndexOf("```");
        if (firstNewline >= 0 && lastFence > firstNewline) {
            return trimmed.substring(firstNewline + 1, lastFence).trim();
        }
        return text;
    }

    public static String extractJson(String text) {
        if (text == null) {return text;}
        var trimmed = text.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {return trimmed;}

        int  objStart = text.indexOf('{');
        int  arrStart = text.indexOf('[');
        int  start;
        char open, close;

        if (objStart >= 0 && (arrStart < 0 || objStart < arrStart)) {
            start = objStart;
            open  = '{';
            close = '}';
        } else if (arrStart >= 0) {
            start = arrStart;
            open  = '[';
            close = ']';
        } else {
            return text;
        }

        int     depth    = 0;
        boolean inString = false;
        boolean escaped  = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\' && inString) {
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (inString) {continue;}

            if (c == open) {depth++;} else if (c == close) {
                depth--;
                if (depth == 0) {
                    return text.substring(start, i + 1);
                }
            }
        }

        return text;
    }

    public sealed

    interface InvocationResult<T> {
        record Success<T>(
        T value, InvocationMetadata
        metadata)implements InvocationResult<T>

        {}

        record ParseError<T>(
        String rawResponse, String
        parseError,
        InvocationMetadata metadata)implements InvocationResult<T>

        {}

        record AgentError<T>(
        String reason, InvocationMetadata
        metadata)implements InvocationResult<T>

        {
            public AgentError(String reason) {
            this(reason, InvocationMetadata.EMPTY);
        }
        }
    }

    public record InvocationMetadata(
            int inputTokens, int outputTokens, int thinkingTokens,
            int cacheReadTokens, int cacheWriteTokens,
            @Nullable Double totalCostUsd, long durationMs, long apiDurationMs) {

        public static final InvocationMetadata EMPTY =
                new InvocationMetadata(0, 0, 0, 0, 0, null, 0L, 0L);
    }
}
