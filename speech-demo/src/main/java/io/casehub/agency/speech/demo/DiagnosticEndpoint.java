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

    @GET
    @Produces(MediaType.TEXT_PLAIN)
    public String test() {
        if (!chatModel.isResolvable()) {
            return "UNAVAILABLE: No ChatModel configured";
        }
        try {
            var response = chatModel.get().chat(ChatRequest.builder()
                    .messages(List.of(
                            SystemMessage.from("Be brief."),
                            UserMessage.from("Say hello in one word")))
                    .build());
            return "OK: " + response.aiMessage().text();
        } catch (Exception e) {
            return "ERROR: " + e.getClass().getName() + ": " + e.getMessage();
        }
    }
}
