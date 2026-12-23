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
package io.casehub.agency.governance.triage;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.casehub.platform.api.governance.TriageContext;
import io.casehub.platform.api.governance.TriageDecision;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmTriageHandlerTest {

    private final ChatModel chatModel = mock(ChatModel.class);
    private final LlmTriageHandler handler = new LlmTriageHandler(chatModel);

    private TriageContext context() {
        return new TriageContext(
                "op-123", "playbook", 1, 3,
                "Step 'validate-input' failed: null pointer on field 'email'",
                Map.of("stepId", "validate-input", "errorType", "NullPointerException"),
                Map.of("caseId", "case-456", "tenancyId", "tenant-1"));
    }

    @Test
    void returnsRetryWhenLlmSuggestsModifications() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(new AiMessage("""
                        {"decision": "retry", "modifications": {"playbook.skipStep": "validate-input"}, "reason": "skip failing validation step"}""")).build());

        var result = handler.evaluate(context());

        assertThat(result).isInstanceOf(TriageDecision.Retry.class);
        var retry = (TriageDecision.Retry) result;
        assertThat(retry.modifications()).containsEntry("playbook.skipStep", "validate-input");
    }

    @Test
    void returnsAbandonWhenLlmRecommendsAbandoning() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(new AiMessage("""
                        {"decision": "abandon", "modifications": {}, "reason": "fundamental data issue, retry would not help"}""")).build());

        var result = handler.evaluate(context());

        assertThat(result).isInstanceOf(TriageDecision.Abandon.class);
        var abandon = (TriageDecision.Abandon) result;
        assertThat(abandon.reason()).contains("fundamental data issue");
    }

    @Test
    void fallsBackToAbandonOnLlmError() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(
                new RuntimeException("connection refused"));

        var result = handler.evaluate(context());

        assertThat(result).isInstanceOf(TriageDecision.Abandon.class);
        var abandon = (TriageDecision.Abandon) result;
        assertThat(abandon.reason()).contains("LLM triage failed");
    }

    @Test
    void fallsBackToAbandonOnParseError() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(
                new AiMessage("I'm not sure what to do here")).build());

        var result = handler.evaluate(context());

        assertThat(result).isInstanceOf(TriageDecision.Abandon.class);
    }

    @Test
    void promptIncludesContextFields() {
        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        when(chatModel.chat(captor.capture())).thenReturn(ChatResponse.builder().aiMessage(new AiMessage("""
                        {"decision": "abandon", "modifications": {}, "reason": "not recoverable"}""")).build());

        handler.evaluate(context());

        var userText = captor.getValue().messages().stream()
                .filter(m -> m instanceof UserMessage).map(m -> ((UserMessage) m).singleText())
                .findFirst().orElse("");
        assertThat(userText).contains("playbook");
        assertThat(userText).contains("validate-input");
        assertThat(userText).contains("null pointer on field 'email'");
        assertThat(userText).contains("NullPointerException");
    }

    @Test
    void promptIncludesAttemptInfo() {
        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        var ctx = new TriageContext("op-1", "playbook", 2, 3,
                "timeout", Map.of(), Map.of());
        when(chatModel.chat(captor.capture())).thenReturn(ChatResponse.builder().aiMessage(new AiMessage("""
                        {"decision": "abandon", "modifications": {}, "reason": "repeated timeout"}""")).build());

        handler.evaluate(ctx);

        var userText = captor.getValue().messages().stream()
                .filter(m -> m instanceof UserMessage).map(m -> ((UserMessage) m).singleText())
                .findFirst().orElse("");
        assertThat(userText).contains("2");
        assertThat(userText).contains("3");
    }

    @Test
    void retryWithEmptyModificationsIsValid() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(new AiMessage("""
                        {"decision": "retry", "modifications": {}, "reason": "transient issue, simple retry should work"}""")).build());

        var result = handler.evaluate(context());

        assertThat(result).isInstanceOf(TriageDecision.Retry.class);
        assertThat(((TriageDecision.Retry) result).modifications()).isEmpty();
    }

    @Test
    void structuredModificationsPreserved() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(new AiMessage("""
                                         {"decision": "retry", "modifications": {"config": {"timeout": 30, "retries": 3}}, "reason": "adjust config"}""")).build());

        var result = handler.evaluate(context());

        assertThat(result).isInstanceOf(TriageDecision.Retry.class);
        var retry = (TriageDecision.Retry) result;
        assertThat(retry.modifications().get("config")).isNotNull();
        assertThat(retry.modifications().get("config").toString()).contains("timeout");
    }

    @Test
    void returnsAbandonWhenAtMaxAttempts() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(new AiMessage("""
                                         {"decision": "retry", "modifications": {}, "reason": "try again"}""")).build());

        var ctx = new TriageContext("op-1", "playbook", 3, 3,
                                    "timeout", Map.of(), Map.of());
        var result = handler.evaluate(ctx);

        assertThat(result).isInstanceOf(TriageDecision.Abandon.class);
        assertThat(((TriageDecision.Abandon) result).reason()).contains("max attempts");
    }

}
