package io.casehub.agency.optimisation.prompt.optimiser;

import io.casehub.agency.optimisation.prompt.OptimisationDataset;
import io.casehub.agency.optimisation.prompt.OptimiserConfig;
import io.casehub.agency.optimisation.prompt.PromptSignature;
import io.casehub.agency.optimisation.prompt.VariantOutcome;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstructionOptimiserTest {

    @Mock ChatModel chatModel;

    private VariantOutcome outcome(String result) {
        return new VariantOutcome("v1", "sig", result, 0.8, null, Instant.now());
    }

    private OptimisationDataset dataset(List<VariantOutcome> outcomes) {
        return new OptimisationDataset(outcomes, List.of());
    }

    private PromptSignature signature() {
        return new PromptSignature("test", "Test", "You are a router.", Object.class, Object.class);
    }

    private void mockLlmResponse(String response) {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage(response)).build());
    }

    @Test
    void idIsInstruction() {
        assertThat(new InstructionOptimiser(chatModel).id()).isEqualTo("instruction");
    }

    @Test
    void producesInstructionDeltaFromLlmResponse() {
        mockLlmResponse("When routing triage tasks, prefer agents with medical domain expertise.");
        var optimiser = new InstructionOptimiser(chatModel);
        var outcomes = List.of(outcome("SUCCESS"), outcome("FAILURE"), outcome("SUCCESS"));
        var result = optimiser.optimise(signature(), null, dataset(outcomes),
                OptimiserConfig.defaults()).toCompletableFuture().join();
        assertThat(result.instructionDelta())
                .isEqualTo("When routing triage tasks, prefer agents with medical domain expertise.");
        assertThat(result.examples()).isEmpty();
    }

    @Test
    void sendsOutcomePatternsInPrompt() {
        mockLlmResponse("Refined instructions.");
        var optimiser = new InstructionOptimiser(chatModel);
        var outcomes = List.of(outcome("SUCCESS"), outcome("FAILURE"));
        optimiser.optimise(signature(), null, dataset(outcomes),
                OptimiserConfig.defaults()).toCompletableFuture().join();
        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture());
        var userText = captor.getValue().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.UserMessage)
                .map(m -> ((dev.langchain4j.data.message.UserMessage) m).singleText())
                .findFirst().orElse("");
        assertThat(userText).contains("SUCCESS");
        assertThat(userText).contains("FAILURE");
    }

    @Test
    void includesBaseSystemPromptInMetaPrompt() {
        mockLlmResponse("delta");
        var optimiser = new InstructionOptimiser(chatModel);
        optimiser.optimise(signature(), null, dataset(List.of(outcome("SUCCESS"))),
                OptimiserConfig.defaults()).toCompletableFuture().join();
        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture());
        var userText = captor.getValue().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.UserMessage)
                .map(m -> ((dev.langchain4j.data.message.UserMessage) m).singleText())
                .findFirst().orElse("");
        assertThat(userText).contains("You are a router.");
    }

    @Test
    void returnsNullDeltaOnEmptyOutcomes() {
        var optimiser = new InstructionOptimiser(chatModel);
        var result = optimiser.optimise(signature(), null, dataset(List.of()),
                OptimiserConfig.defaults()).toCompletableFuture().join();
        assertThat(result.instructionDelta()).isNull();
    }

    @Test
    void returnsNullDeltaOnLlmFailure() {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenThrow(new RuntimeException("LLM unavailable"));
        var optimiser = new InstructionOptimiser(chatModel);
        var result = optimiser.optimise(signature(), null, dataset(List.of(outcome("SUCCESS"))),
                OptimiserConfig.defaults()).toCompletableFuture().join();
        assertThat(result.instructionDelta()).isNull();
    }

    @Test
    void treatsBlankResponseAsNullDelta() {
        mockLlmResponse("   ");
        var optimiser = new InstructionOptimiser(chatModel);
        var result = optimiser.optimise(signature(), null, dataset(List.of(outcome("SUCCESS"))),
                OptimiserConfig.defaults()).toCompletableFuture().join();
        assertThat(result.instructionDelta()).isNull();
    }

    @Test
    void blankResponsePreservesParentDelta() {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage("   ")).build());
        var parent = new io.casehub.agency.optimisation.prompt.PromptVariant(
                "sig", "v-parent", List.of(), "Be concise and precise",
                0.8, Instant.now(), null, 0);
        var optimiser = new InstructionOptimiser(chatModel);
        var result = optimiser.optimise(signature(), parent, dataset(List.of(outcome("SUCCESS"))),
                                        OptimiserConfig.defaults()).toCompletableFuture().join();
        assertThat(result.instructionDelta()).isEqualTo("Be concise and precise");
    }

}
