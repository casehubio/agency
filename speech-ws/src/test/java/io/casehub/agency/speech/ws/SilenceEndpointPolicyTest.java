package io.casehub.agency.speech.ws;

import io.casehub.connectors.voice.spi.EndpointAction;
import io.casehub.connectors.voice.spi.RecognitionStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SilenceEndpointPolicyTest {

    private final RecognitionStream stream = mock(RecognitionStream.class);

    @Test
    void continuesBeforeSpeechStarts() {
        var policy = new SilenceEndpointPolicy(500, 300);
        assertThat(policy.evaluate(stream, "")).isEqualTo(EndpointAction.CONTINUE);
        assertThat(policy.evaluate(stream, null)).isEqualTo(EndpointAction.CONTINUE);
    }

    @Test
    void continuesDuringSpeech() {
        var policy = new SilenceEndpointPolicy(500, 300);
        assertThat(policy.evaluate(stream, "hello")).isEqualTo(EndpointAction.CONTINUE);
        assertThat(policy.evaluate(stream, "hello world")).isEqualTo(EndpointAction.CONTINUE);
    }

    @Test
    void continuesDuringBriefSilenceAfterSpeech() {
        var policy = new SilenceEndpointPolicy(500, 0);
        policy.evaluate(stream, "hello");
        assertThat(policy.evaluate(stream, "")).isEqualTo(EndpointAction.CONTINUE);
    }

    @Test
    void detectsEndpointAfterSufficientSilence() throws Exception {
        var policy = new SilenceEndpointPolicy(50, 0);
        policy.evaluate(stream, "hello");
        policy.evaluate(stream, "");
        Thread.sleep(60);
        assertThat(policy.evaluate(stream, "")).isEqualTo(EndpointAction.ENDPOINT_DETECTED);
    }

    @Test
    void silenceResetWhenSpeechResumes() throws Exception {
        var policy = new SilenceEndpointPolicy(100, 0);
        policy.evaluate(stream, "hello");
        policy.evaluate(stream, "");
        Thread.sleep(50);
        policy.evaluate(stream, "more speech");
        policy.evaluate(stream, "");
        assertThat(policy.evaluate(stream, "")).isEqualTo(EndpointAction.CONTINUE);
    }

    @Test
    void requiresMinSpeechBeforeDetection() {
        var policy = new SilenceEndpointPolicy(0, 5000);
        policy.evaluate(stream, "hi");
        assertThat(policy.evaluate(stream, "")).isEqualTo(EndpointAction.CONTINUE);
    }

    @Test
    void resetsAfterDetection() throws Exception {
        var policy = new SilenceEndpointPolicy(50, 0);
        policy.evaluate(stream, "hello");
        policy.evaluate(stream, "");
        Thread.sleep(60);
        assertThat(policy.evaluate(stream, "")).isEqualTo(EndpointAction.ENDPOINT_DETECTED);
        assertThat(policy.evaluate(stream, "")).isEqualTo(EndpointAction.CONTINUE);
    }
}
