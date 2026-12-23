package io.casehub.agency.speech.demo;


import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.Path;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The diagnostic endpoint moved here from the speech-ws library (casehubio/agency#559, F6). */
class DiagnosticEndpointTest {

    @Test
    void isServedByTheDemoAtDiag() {
        assertThat(DiagnosticEndpoint.class.getAnnotation(Path.class).value()).isEqualTo("/diag");
    }

    @Test
    @SuppressWarnings("unchecked")
    void reportsUnavailableWithoutCallingAnythingWhenNoProviderIsConfigured() {
        Instance<dev.langchain4j.model.chat.ChatModel> provider = mock(Instance.class);
        when(provider.isResolvable()).thenReturn(false);
        var endpoint = new DiagnosticEndpoint();
        endpoint.chatModel = provider;

        assertThat(endpoint.test()).startsWith("UNAVAILABLE");
        verify(provider, never()).get();
    }
}
