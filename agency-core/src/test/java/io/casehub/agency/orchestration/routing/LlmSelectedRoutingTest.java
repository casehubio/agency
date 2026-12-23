package io.casehub.agency.orchestration.routing;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.routing.RoutingContext;
import io.casehub.agency.orchestration.routing.RoutingDecision;
import io.casehub.eidos.api.AgentCapability;
import io.casehub.eidos.api.AgentDescriptor;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.casehub.worker.api.Worker;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LlmSelectedRoutingTest {

    @Mock ChatModel chatModel;

    private RoutingCandidate candidate(String name, String briefing) {
        var descriptor = AgentDescriptor.builder()
                .agentId(name)
                .name(name)
                .slot("agent")
                .tenancyId("test")
                .capabilities(List.of(
                        AgentCapability.builder().name("default").build()))
                .briefing(briefing)
                .build();
        var worker = Worker.builder().name(name).capabilityName("default").noFunction().build();
        return new RoutingCandidate(AgentRef.worker(worker), descriptor);
    }

    private void agentReturns(String text) {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage(text)).build());
    }

    @Nested
    class AgentSelection {
        @Test
        void selectsAgentNamedByLlm() {
            var reviewer = candidate("reviewer", "Reviews code for bugs");
            var implementor = candidate("implementor", "Writes code");
            agentReturns("{\"agent\": \"reviewer\", \"reason\": \"Code review task\"}");

            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("Review this code", List.of(reviewer, implementor), "state");
            var decision = routing.route(ctx);

            assertThat(decision).isInstanceOf(RoutingDecision.Selected.class);
            var selected = (RoutingDecision.Selected) decision;
            assertThat(selected.agents()).hasSize(1);
            assertThat(selected.agents().get(0)).isEqualTo(reviewer.ref());
        }

        @Test
        void selectsSecondAgent() {
            var reviewer = candidate("reviewer", "Reviews code");
            var implementor = candidate("implementor", "Writes code");
            agentReturns("{\"agent\": \"implementor\", \"reason\": \"Implementation task\"}");

            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("Implement feature X", List.of(reviewer, implementor), "state");
            var decision = routing.route(ctx);

            assertThat(decision).isInstanceOf(RoutingDecision.Selected.class);
            assertThat(((RoutingDecision.Selected) decision).agents().get(0))
                    .isEqualTo(implementor.ref());
        }
    }

    @Nested
    class UnresolvableCases {
        @Test
        void returnsUnresolvableWhenLlmReturnsUnknownAgent() {
            var reviewer = candidate("reviewer", "Reviews code");
            agentReturns("{\"agent\": \"unknown-agent\", \"reason\": \"Not sure\"}");

            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("task", List.of(reviewer), "state");
            var decision = routing.route(ctx);

            assertThat(decision).isInstanceOf(RoutingDecision.Unresolvable.class);
            assertThat(((RoutingDecision.Unresolvable) decision).reason())
                    .contains("unknown-agent");
        }

        @Test
        void returnsDoneWhenLlmReturnsDone() {
            var reviewer = candidate("reviewer", "Reviews code");
            agentReturns("{\"agent\": \"done\", \"reason\": \"Task complete\"}");

            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("task", List.of(reviewer), "state");
            var decision = routing.route(ctx);

            assertThat(decision).isInstanceOf(RoutingDecision.Done.class);
            assertThat(((RoutingDecision.Done) decision).result()).isEqualTo("Task complete");
        }

        @Test
        void returnsUnresolvableWhenAgentProviderThrows() {
            when(chatModel.chat(any(ChatRequest.class)))
                    .thenThrow(new RuntimeException("LLM unavailable"));

            var reviewer = candidate("reviewer", "Reviews code");
            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("task", List.of(reviewer), "state");
            var decision = routing.route(ctx);

            assertThat(decision).isInstanceOf(RoutingDecision.Unresolvable.class);
            assertThat(((RoutingDecision.Unresolvable) decision).reason())
                    .contains("LLM unavailable");
        }

        @Test
        void returnsUnresolvableWhenResponseUnparseable() {
            agentReturns("this is not json at all");

            var reviewer = candidate("reviewer", "Reviews code");
            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("task", List.of(reviewer), "state");
            var decision = routing.route(ctx);

            assertThat(decision).isInstanceOf(RoutingDecision.Unresolvable.class);
        }
    }

    @Nested
    class NullDescriptors {
        @Test
        void worksWithCandidatesWithoutDescriptors() {
            var worker = Worker.builder().name("plain-worker").capabilityName("default").noFunction().build();
            var noDescriptor = new RoutingCandidate(AgentRef.worker(worker), null);
            var withDescriptor = candidate("reviewer", "Reviews code");
            agentReturns("{\"agent\": \"reviewer\", \"reason\": \"Has capabilities\"}");

            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("task", List.of(noDescriptor, withDescriptor), "state");
            var decision = routing.route(ctx);

            assertThat(decision).isInstanceOf(RoutingDecision.Selected.class);
            assertThat(((RoutingDecision.Selected) decision).agents().get(0))
                    .isEqualTo(withDescriptor.ref());
        }

        @Test
        void canSelectCandidateWithoutDescriptor() {
            var worker = Worker.builder().name("plain-worker").capabilityName("default").noFunction().build();
            var noDescriptor = new RoutingCandidate(AgentRef.worker(worker), null);
            agentReturns("{\"agent\": \"plain-worker\", \"reason\": \"Only option\"}");

            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("task", List.of(noDescriptor), "state");
            var decision = routing.route(ctx);

            assertThat(decision).isInstanceOf(RoutingDecision.Selected.class);
        }
    }

    @Nested
    class PromptConstruction {
        @Test
        void includesTaskDescriptionInPrompt() {
            var reviewer = candidate("reviewer", "Reviews code for bugs");
            agentReturns("{\"agent\": \"reviewer\", \"reason\": \"match\"}");

            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("Review the authentication module",
                    List.of(reviewer), "state");
            routing.route(ctx);

            var captor = ArgumentCaptor.forClass(ChatRequest.class);
            verify(chatModel).chat(captor.capture());
            var userMsg = captor.getValue().messages().stream()
                    .filter(m -> m instanceof UserMessage).map(m -> ((UserMessage) m).singleText())
                    .findFirst().orElseThrow();
            assertThat(userMsg)
                    .contains("Review the authentication module");
        }

        @Test
        void includesAgentDescriptionsInPrompt() {
            var reviewer = candidate("reviewer", "Reviews code for bugs and style issues");
            agentReturns("{\"agent\": \"reviewer\", \"reason\": \"match\"}");

            var routing = new LlmSelectedRouting<String>(chatModel);
            var ctx = new RoutingContext<>("task", List.of(reviewer), "state");
            routing.route(ctx);

            var captor = ArgumentCaptor.forClass(ChatRequest.class);
            verify(chatModel).chat(captor.capture());
            var userMsg = captor.getValue().messages().stream()
                    .filter(m -> m instanceof UserMessage).map(m -> ((UserMessage) m).singleText())
                    .findFirst().orElseThrow();
            assertThat(userMsg)
                    .contains("reviewer")
                    .contains("Reviews code for bugs and style issues");
        }

        @Test
        void includesStateInPromptViaRenderer() {
            var promptCapture = new AtomicReference<String>();
            var provider = createCapturingProvider(promptCapture);
            var routing = new LlmSelectedRouting<Map<String, Object>>(provider,
                    state -> "completed: " + state.get("done"));

            var candidate = new RoutingCandidate(
                    AgentRef.external(x -> completedFuture(AgentResult.success(null, "ok"))),
                    null);
            var context = new RoutingContext<>("review code",
                    List.of(candidate), Map.<String, Object>of("done", "static analysis"));

            routing.route(context);

            assertThat(promptCapture.get()).contains("Current state:");
            assertThat(promptCapture.get()).contains("completed: static analysis");
        }

        @Test
        void includesWorkerDescriptionInAgentCard() {
            var promptCapture = new AtomicReference<String>();
            var provider = createCapturingProvider(promptCapture);
            var routing = new LlmSelectedRouting<String>(provider);

            var worker = Worker.builder()
                    .name("code-reviewer")
                    .capabilityName("review")
                    .noFunction()
                    .description("Reviews code for bugs, style, and security issues")
                    .build();
            var candidate = new RoutingCandidate(AgentRef.worker(worker), null);
            var context = new RoutingContext<>("review PR", List.of(candidate), "state");

            routing.route(context);

            assertThat(promptCapture.get()).contains("Reviews code for bugs, style, and security issues");
        }
    }

    @Nested
    class ReasonExtraction {
        @Test
        void extractsReasonFromLlmResponse() {
            var provider = createProviderReturning(
                    "{\"agent\": \"reviewer\", \"reason\": \"best domain match for Java code\"}");
            var routing = new LlmSelectedRouting<String>(provider);

            var candidate = new RoutingCandidate(
                    AgentRef.external(x -> completedFuture(AgentResult.success(null, "ok"))),
                    AgentDescriptor.builder().agentId("a1").name("reviewer").slot("review").tenancyId("t1").build());
            var context = new RoutingContext<>("task", List.of(candidate), "state");

            var decision = routing.route(context);

            assertThat(decision).isInstanceOf(RoutingDecision.Selected.class);
            var selected = (RoutingDecision.Selected) decision;
            assertThat(selected.reason()).isEqualTo("best domain match for Java code");
        }
    }

    // --- Helpers ---

    private ChatModel createCapturingProvider(AtomicReference<String> promptCapture) {
        var mock = org.mockito.Mockito.mock(ChatModel.class);
        when(mock.chat(any(ChatRequest.class))).thenAnswer(invocation -> {
            var request = invocation.getArgument(0, ChatRequest.class);
            var userText = request.messages().stream()
                    .filter(m -> m instanceof UserMessage).map(m -> ((UserMessage) m).singleText())
                    .findFirst().orElse("");
            promptCapture.set(userText);
            return ChatResponse.builder().aiMessage(new AiMessage("{\"agent\": \"dummy\", \"reason\": \"test\"}")).build();
        });
        return mock;
    }

    private ChatModel createProviderReturning(String text) {
        var mock = org.mockito.Mockito.mock(ChatModel.class);
        when(mock.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage(text)).build());
        return mock;
    }
}
