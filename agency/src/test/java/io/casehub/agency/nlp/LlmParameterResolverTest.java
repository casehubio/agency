package io.casehub.agency.nlp;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.casehub.platform.api.nlp.ResolutionTrace;
import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LlmParameterResolverTest {

    // --- Theme 4: Degradation ---

    @Test
    void level1_emptyContextReturnsFieldsUnchanged() {
        var resolver = new LlmParameterResolver(unsatisfiedInstance());
        var fields = Map.of("amount", "500", "toAccountId", "savings");

        var result = resolver.resolve(fields, List.of());

        assertEquals(fields, result);
    }

    @Test
    void level2_agentProviderUnsatisfiedReturnsUnchanged() {
        var resolver = new LlmParameterResolver(unsatisfiedInstance());
        var fields = Map.of("amount", "half");
        var context = List.of(trace("check-balance", "banking",
                Map.of("balance", "4230"), "Balance: $4,230"));

        var result = resolver.resolve(fields, context);

        assertEquals(fields, result);
    }

    @Test
    void level3_llmErrorReturnsUnchanged() {
        var provider = errorProvider("Service unavailable");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("amount", "half");
        var context = List.of(trace("check-balance", "banking",
                Map.of("balance", "4230"), "ok"));

        var result = resolver.resolve(fields, context);

        assertEquals(fields, result);
    }

    @Test
    void level4_malformedJsonReturnsUnchanged() {
        var provider = scriptedProvider("not valid json at all");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("amount", "half");
        var context = List.of(trace("check-balance", "banking",
                Map.of("balance", "4230"), "ok"));

        var result = resolver.resolve(fields, context);

        assertEquals(fields, result);
    }

    // --- Theme 1: Arithmetic references ---

    @Test
    void level1_literalValuesPassThrough() {
        var provider = scriptedProvider("{\"amount\": \"500\", \"toAccountId\": \"savings\"}");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("amount", "500", "toAccountId", "savings");
        var context = List.of(trace("prior", "banking", Map.of("balance", "1000"), "ok"));

        var result = resolver.resolve(fields, context);

        assertEquals("500", result.get("amount"));
        assertEquals("savings", result.get("toAccountId"));
    }

    @Test
    void level2_halfResolvesFromPriorBalance() {
        var provider = scriptedProvider("{\"amount\": \"2115\", \"toAccountId\": \"savings\"}");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("amount", "half", "toAccountId", "savings");
        var context = List.of(trace("check-balance", "banking",
                Map.of("balance", "4230"), "Balance: $4,230"));

        var result = resolver.resolve(fields, context);

        assertEquals("2115", result.get("amount"));
        assertEquals("savings", result.get("toAccountId"));
    }

    @Test
    void level3_doubleAndThirdResolve() {
        var provider = scriptedProvider("{\"amount\": \"2000\"}");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("amount", "double");
        var context = List.of(trace("prior", "banking",
                Map.of("amount", "1000"), "ok"));

        var result = resolver.resolve(fields, context);

        assertEquals("2000", result.get("amount"));
    }

    @Test
    void level4_arithmeticWithNoContextFallsThrough() {
        var resolver = new LlmParameterResolver(satisfiedInstance(scriptedProvider("{}")));
        var fields = Map.of("amount", "half");

        var result = resolver.resolve(fields, List.of());

        assertEquals("half", result.get("amount"));
    }

    // --- Theme 2: Pronoun references ---

    @Test
    void level1_sameAccountResolvesFromPriorTrace() {
        var provider = scriptedProvider("{\"accountId\": \"ACC-123\"}");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("accountId", "the same account");
        var context = List.of(trace("check-balance", "banking",
                Map.of("accountId", "ACC-123"), "ok"));

        var result = resolver.resolve(fields, context);

        assertEquals("ACC-123", result.get("accountId"));
    }

    @Test
    void level2_thatAmountResolvesFromPriorTrace() {
        var provider = scriptedProvider("{\"amount\": \"500\"}");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("amount", "that amount");
        var context = List.of(trace("transfer", "banking",
                Map.of("amount", "500"), "ok"));

        var result = resolver.resolve(fields, context);

        assertEquals("500", result.get("amount"));
    }

    @Test
    void level3_multiplePriorTracesUseMostRecent() {
        var provider = scriptedProvider("{\"accountId\": \"ACC-456\"}");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("accountId", "the same account");
        var context = List.of(
                trace("old-action", "banking", Map.of("accountId", "ACC-123"), "ok"),
                trace("recent-action", "banking", Map.of("accountId", "ACC-456"), "ok")
        );

        var result = resolver.resolve(fields, context);

        assertEquals("ACC-456", result.get("accountId"));
    }

    @Test
    void level4_ambiguousPronounReturnsUnchanged() {
        var provider = scriptedProvider("{\"target\": \"that\"}");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("target", "that");
        var context = List.of(trace("prior", "banking", Map.of("other", "value"), "ok"));

        var result = resolver.resolve(fields, context);

        assertEquals("that", result.get("target"));
    }

    // --- Theme 3: Implicit context ---

    @Test
    void level1_transferAfterBalanceCheckInfersSourceAccount() {
        var provider = scriptedProvider(
                "{\"amount\": \"500\", \"toAccountId\": \"savings\", \"fromAccountId\": \"checking\"}");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("amount", "500", "toAccountId", "savings");
        var context = List.of(trace("check-balance", "banking",
                Map.of("accountId", "checking", "balance", "4230"), "Balance: $4,230"));

        var result = resolver.resolve(fields, context);

        assertEquals("500", result.get("amount"));
        assertEquals("savings", result.get("toAccountId"));
        assertEquals("checking", result.get("fromAccountId"));
    }

    @Test
    void level2_noImplicitContextWhenNamespacesDiffer() {
        var provider = scriptedProvider("{\"amount\": \"500\"}");
        var resolver = new LlmParameterResolver(satisfiedInstance(provider));
        var fields = Map.of("amount", "500");
        var context = List.of(trace("unrelated", "shopping",
                Map.of("accountId", "SHOP-1"), "ok"));

        var result = resolver.resolve(fields, context);

        assertEquals("500", result.get("amount"));
        assertNull(result.get("accountId"));
    }

    // --- Helpers ---

    private static ResolutionTrace trace(String action, String namespace,
                                          Map<String, String> fields, String outcome) {
        return new ResolutionTrace(action, namespace, fields, outcome);
    }

    static Instance<ChatModel> unsatisfiedInstance() {
        return new StubInstance<>(null, true);
    }

    static Instance<ChatModel> satisfiedInstance(ChatModel chatModel) {
        return new StubInstance<>(chatModel, false);
    }

    static ChatModel scriptedProvider(String response) {
        ChatModel model = org.mockito.Mockito.mock(ChatModel.class);
        org.mockito.Mockito.when(model.chat(org.mockito.ArgumentMatchers.any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(new AiMessage(response)).build());
        return model;
    }

    static ChatModel errorProvider(String message) {
        ChatModel model = org.mockito.Mockito.mock(ChatModel.class);
        org.mockito.Mockito.when(model.chat(org.mockito.ArgumentMatchers.any(ChatRequest.class)))
                .thenThrow(new RuntimeException(message));
        return model;
    }

    private record StubInstance<T>(T value, boolean unsatisfied)
            implements Instance<T> {
        @Override public T get() { return value; }
        @Override public boolean isUnsatisfied() { return unsatisfied; }
        @Override public boolean isResolvable() { return !unsatisfied; }
        @Override public boolean isAmbiguous() { return false; }
        @Override public void destroy(T instance) {}
        @Override public Handle<T> getHandle() { return null; }
        @Override public Iterable<Handle<T>> handles() { return List.of(); }
        @Override public Instance<T> select(java.lang.annotation.Annotation... qualifiers) { return this; }
        @Override public <U extends T> Instance<U> select(Class<U> subtype, java.lang.annotation.Annotation... qualifiers) { return null; }
        @Override public <U extends T> Instance<U> select(jakarta.enterprise.util.TypeLiteral<U> subtype, java.lang.annotation.Annotation... qualifiers) { return null; }
        @Override public Iterator<T> iterator() { return Collections.emptyIterator(); }
    }
}
