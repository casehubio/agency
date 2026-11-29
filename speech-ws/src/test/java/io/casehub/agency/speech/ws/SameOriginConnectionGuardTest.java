package io.casehub.agency.speech.ws;

import io.casehub.agency.speech.ws.SpeechConnectionGuard.Allow;
import io.casehub.agency.speech.ws.SpeechConnectionGuard.ConnectionRequest;
import io.casehub.agency.speech.ws.SpeechConnectionGuard.Deny;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SameOriginConnectionGuardTest {

    private final SameOriginConnectionGuard guard = new SameOriginConnectionGuard(Set.of());

    private static ConnectionRequest request(String host, String origin) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        if (host != null) headers.put("Host", List.of(host));
        if (origin != null) headers.put("Origin", List.of(origin));
        return new ConnectionRequest("/ws/avatar", null, headers);
    }

    @Test
    void allowsAPageServedFromTheSameHost() {
        assertThat(guard.check(request("app.example.com", "https://app.example.com"))).isInstanceOf(Allow.class);
        assertThat(guard.check(request("localhost:8080", "http://localhost:8080"))).isInstanceOf(Allow.class);
    }

    @Test
    void comparesHostsIgnoringCase() {
        assertThat(guard.check(request("App.Example.com", "https://app.example.COM"))).isInstanceOf(Allow.class);
    }

    @Test
    void deniesAPageFromAnotherSite() {
        assertThat(guard.check(request("app.example.com", "https://evil.example.net"))).isInstanceOf(Deny.class);
    }

    @Test
    void deniesTheSameHostOnADifferentPort() {
        assertThat(guard.check(request("localhost:8080", "http://localhost:3000"))).isInstanceOf(Deny.class);
    }

    @Test
    void deniesAHostThatOnlyStartsWithTheServedHost() {
        assertThat(guard.check(request("app.example.com", "https://app.example.com.evil.net"))).isInstanceOf(Deny.class);
    }

    @Test
    void deniesAnOpaqueOrUnparseableOrigin() {
        assertThat(guard.check(request("app.example.com", "null"))).isInstanceOf(Deny.class);
        assertThat(guard.check(request("app.example.com", "not a url"))).isInstanceOf(Deny.class);
    }

    @Test
    void deniesAnOriginWhenThereIsNoHostToCompareItWith() {
        assertThat(guard.check(request(null, "https://app.example.com"))).isInstanceOf(Deny.class);
    }

    @Test
    void allowsARequestWithNoOriginBecauseItIsNotABrowser() {
        assertThat(guard.check(request("app.example.com", null))).isInstanceOf(Allow.class);
    }

    @Test
    void allowsAConfiguredExtraOrigin() {
        var configured = new SameOriginConnectionGuard(Set.of("https://Console.example.com/"));

        assertThat(configured.check(request("api.example.com", "https://console.example.com"))).isInstanceOf(Allow.class);
        assertThat(configured.check(request("api.example.com", "https://other.example.com"))).isInstanceOf(Deny.class);
    }

    @Test
    void readsHeadersIgnoringCase() {
        var lowerCased = new ConnectionRequest("/ws/avatar", null,
                Map.of("host", List.of("app.example.com"), "origin", List.of("https://evil.example.net")));

        assertThat(guard.check(lowerCased)).isInstanceOf(Deny.class);
    }
}
