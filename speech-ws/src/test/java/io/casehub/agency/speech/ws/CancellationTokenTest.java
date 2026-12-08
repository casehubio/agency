package io.casehub.agency.speech.ws;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CancellationTokenTest {

    @Test
    void newTokenIsNotCancelled() {
        var token = new CancellationToken();
        assertThat(token.isCancelled()).isFalse();
    }

    @Test
    void cancelMakesTokenCancelled() {
        var token = new CancellationToken();
        token.cancel();
        assertThat(token.isCancelled()).isTrue();
    }

    @Test
    void throwIfCancelledDoesNothingWhenNotCancelled() {
        var token = new CancellationToken();
        assertThatCode(token::throwIfCancelled).doesNotThrowAnyException();
    }

    @Test
    void throwIfCancelledThrowsWhenCancelled() {
        var token = new CancellationToken();
        token.cancel();
        assertThatThrownBy(token::throwIfCancelled)
                .isInstanceOf(TurnCancelledException.class);
    }

    @Test
    void cancelIsVisibleAcrossThreads() throws Exception {
        var token = new CancellationToken();
        var latch = new CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            token.cancel();
            latch.countDown();
        });
        assertThat(latch.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(token.isCancelled()).isTrue();
    }
}
