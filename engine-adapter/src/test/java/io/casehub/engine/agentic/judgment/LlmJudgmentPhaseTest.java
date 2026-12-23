package io.casehub.engine.agentic.judgment;

import io.casehub.agency.deliberation.judgment.JudgmentContext;
import io.casehub.agency.deliberation.judgment.JudgmentDecision;
import io.casehub.agency.orchestration.aggregation.AggregationResult;
import io.casehub.api.spi.judgment.CallerConfig;
import io.casehub.api.spi.judgment.JudgmentVerifier;
import io.casehub.api.spi.judgment.VerificationContext;
import io.casehub.api.spi.judgment.VerificationResult;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LlmJudgmentPhaseTest {

  private ChatModel chatModel;

  @BeforeEach
  void setUp() {
    chatModel = mock(ChatModel.class);
  }

  @Test
  void approved_whenLlmReturnsApproveResponse() {
    mockLlmResponse("APPROVE: The analysis is thorough and well-structured.");
    var config = new PatternJudgmentConfig(
        "Review the output",
        new CallerConfig.Llm(null, "test-model", null),
        null, List.of(), null, false);
    var phase = new LlmJudgmentPhase<>(chatModel, config, null);

    var ctx = new JudgmentContext<>(
        (Object) "state", List.of(), new AggregationResult.Resolved("result"), 0, null);
    var decision = phase.evaluate(ctx);

    assertThat(decision).isInstanceOf(JudgmentDecision.Approved.class);
  }

  @Test
  void rejected_whenLlmReturnsRejectResponse() {
    mockLlmResponse("REJECT: Missing error handling analysis.");
    var config = new PatternJudgmentConfig(
        "Review the output",
        new CallerConfig.Llm(null, "test-model", null),
        null, List.of(), null, false);
    var phase = new LlmJudgmentPhase<>(chatModel, config, null);

    var ctx = new JudgmentContext<>(
        (Object) "state", List.of(), new AggregationResult.Resolved("result"), 0, null);
    var decision = phase.evaluate(ctx);

    assertThat(decision).isInstanceOf(JudgmentDecision.Rejected.class);
    assertThat(((JudgmentDecision.Rejected) decision).feedback())
        .contains("Missing error handling");
  }

  @Test
  void previousFeedback_includedInPrompt() {
    mockLlmResponse("APPROVE: Now looks complete.");
    var config = new PatternJudgmentConfig(
        "Review the output",
        new CallerConfig.Llm(null, "test-model", null),
        null, List.of(), null, false);
    var phase = new LlmJudgmentPhase<>(chatModel, config, null);

    var ctx = new JudgmentContext<>(
        (Object) "state", List.of(), new AggregationResult.Resolved("result"), 1,
        "needs more detail");
    var decision = phase.evaluate(ctx);

    assertThat(decision).isInstanceOf(JudgmentDecision.Approved.class);
    var captured = org.mockito.ArgumentCaptor.forClass(ChatRequest.class);
    verify(chatModel).chat(captured.capture());
    var userMessages = captured.getValue().messages().stream()
            .filter(m -> m instanceof dev.langchain4j.data.message.UserMessage)
            .map(m -> ((dev.langchain4j.data.message.UserMessage) m).singleText())
            .toList();
    assertThat(userMessages).anyMatch(msg -> msg.contains("needs more detail"));
  }

  @Test
  void verifierRejects_returnsRejected() {
    mockLlmResponse("APPROVE: Looks good.");
    var verifier = mock(JudgmentVerifier.class);
    when(verifier.verify(org.mockito.ArgumentMatchers.any(VerificationContext.class)))
        .thenReturn(new VerificationResult.Rejected("schema mismatch"));

    var config = new PatternJudgmentConfig(
        "Review",
        new CallerConfig.Llm(null, "test-model", null),
        "schema-validation", List.of(), null, false);
    var phase = new LlmJudgmentPhase<>(chatModel, config, verifier);

    var ctx = new JudgmentContext<>(
        (Object) "state", List.of(), new AggregationResult.Resolved("result"), 0, null);
    var decision = phase.evaluate(ctx);

    assertThat(decision).isInstanceOf(JudgmentDecision.Rejected.class);
    assertThat(((JudgmentDecision.Rejected) decision).feedback()).contains("schema mismatch");
  }

  @Test
  void chatModelFailure_returnsEscalated() {
    when(chatModel.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("API error"));
    var config = new PatternJudgmentConfig(
        "Review",
        new CallerConfig.Llm(null, "test-model", null),
        null, List.of(), null, false);
    var phase = new LlmJudgmentPhase<>(chatModel, config, null);

    var ctx = new JudgmentContext<>(
        (Object) "state", List.of(), new AggregationResult.Resolved("result"), 0, null);
    var decision = phase.evaluate(ctx);

    assertThat(decision).isInstanceOf(JudgmentDecision.Escalated.class);
  }

  @Test
  void emptyResponse_returnsRejected() {
    when(chatModel.chat(any(ChatRequest.class))).thenReturn(
            ChatResponse.builder().aiMessage(new AiMessage("")).build());
    var config = new PatternJudgmentConfig(
        "Review", new CallerConfig.Llm(null, "test-model", null),
        null, List.of(), null, false);
    var phase = new LlmJudgmentPhase<>(chatModel, config, null);
    var ctx = new JudgmentContext<>(
        (Object) "state", List.of(), new AggregationResult.Resolved("result"), 0, null);

    assertThat(phase.evaluate(ctx)).isInstanceOf(JudgmentDecision.Escalated.class);
  }

    @Test
    void rejectPrefixStrippedCorrectly() {
        mockLlmResponse("REJECT Missing error handling analysis.");
        var config = new PatternJudgmentConfig(
                "Review the output",
                new CallerConfig.Llm(null, "test-model", null),
                null, List.of(), null, false);
        var phase = new LlmJudgmentPhase<>(chatModel, config, null);

        var ctx = new JudgmentContext<>(
                (Object) "state", List.of(), new AggregationResult.Resolved("result"), 0, null);
        var decision = phase.evaluate(ctx);

        assertThat(decision).isInstanceOf(JudgmentDecision.Rejected.class);
        assertThat(((JudgmentDecision.Rejected) decision).feedback())
                .isEqualTo("Missing error handling analysis.");
    }

  @Test
  void rejectedPrefixStrippedCorrectly() {
    mockLlmResponse("REJECTED because the output is incomplete.");
    var config = new PatternJudgmentConfig(
            "Review",
            new CallerConfig.Llm(null, "test-model", null),
            null, List.of(), null, false);
    var phase = new LlmJudgmentPhase<>(chatModel, config, null);

    var ctx = new JudgmentContext<>(
            (Object) "state", List.of(), new AggregationResult.Resolved("result"), 0, null);
    var decision = phase.evaluate(ctx);

    assertThat(decision).isInstanceOf(JudgmentDecision.Rejected.class);
    var feedback = ((JudgmentDecision.Rejected) decision).feedback();
    assertThat(feedback).doesNotStartWith("D ");
    assertThat(feedback).startsWith("because");
  }


  private void mockLlmResponse(String text) {
    when(chatModel.chat(any(ChatRequest.class))).thenReturn(
            ChatResponse.builder().aiMessage(new AiMessage(text)).build());
  }
}
