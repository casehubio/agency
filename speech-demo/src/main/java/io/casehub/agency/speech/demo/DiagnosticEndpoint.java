package io.casehub.agency.speech.demo;

import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import java.util.List;

/**
 * Demo-only check that the configured LLM provider answers. Every request makes a paid LLM call,
 * which is why this lives in the demo application and not in the speech-ws library.
 */
@Path("/diag")
public class DiagnosticEndpoint {

    @Inject
    Instance<ChatModel> chatModel;
    @Inject
    Instance<dev.langchain4j.model.chat.StreamingChatModel> streamingChatModel;


    @GET
    @Produces(MediaType.TEXT_PLAIN)
    public String test() {
        if (!chatModel.isResolvable()) {
            return "UNAVAILABLE: No ChatModel configured";
        }
        var sb = new StringBuilder();
        try {
            var response = chatModel.get().chat(ChatRequest.builder()
                                                           .messages(List.of(
                                                                   SystemMessage.from("Be brief."),
                                                                   UserMessage.from("Say hello in one word")))
                                                           .build());
            sb.append("SYNC OK: ").append(response.aiMessage().text());
        } catch (Exception e) {
            sb.append("SYNC ERROR: ").append(e.getClass().getName()).append(": ").append(e.getMessage());
        }
        if (streamingChatModel.isResolvable()) {
            try {
                var result = new java.util.concurrent.CompletableFuture<String>();
                streamingChatModel.get().chat(ChatRequest.builder()
                                                         .messages(List.of(
                                                                 SystemMessage.from("Be brief."),
                                                                 UserMessage.from("Say hello in one word")))
                                                         .build(),
                                              new dev.langchain4j.model.chat.response.StreamingChatResponseHandler() {
                                                  @Override
                                                  public void onCompleteResponse(dev.langchain4j.model.chat.response.ChatResponse r) {
                                                      result.complete(r.aiMessage() != null ? r.aiMessage().text() : "");
                                                  }

                                                  @Override
                                                  public void onError(Throwable error) {
                                                      result.completeExceptionally(error);
                                                  }
                                              });
                sb.append(" | STREAM OK: ").append(result.get(30, java.util.concurrent.TimeUnit.SECONDS));
            } catch (Exception e) {
                sb.append(" | STREAM ERROR: ").append(e.getMessage());
            }
        } else {
            sb.append(" | STREAM: not configured");
        }
        return sb.toString();
    }
}
