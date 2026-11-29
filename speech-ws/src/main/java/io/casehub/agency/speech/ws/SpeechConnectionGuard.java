package io.casehub.agency.speech.ws;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Decides whether a client may open the avatar WebSocket ({@code /ws/avatar}).
 *
 * <p>This is the hook for authenticating connections. An application supplies its own guard as a
 * CDI bean and inspects whatever the handshake carries: a session cookie, an
 * {@code Authorization} header, a token in the query string. The endpoint asks the guard before
 * it builds a session, so a denied connection costs nothing and reaches neither the LLM nor the
 * speech services.
 *
 * <p>When the application supplies no guard, {@link SameOriginConnectionGuard} is used. It stops
 * a page on another site from opening the socket in a visitor's browser; it does not
 * authenticate anyone.
 */
@FunctionalInterface
public interface SpeechConnectionGuard {

    Decision check(ConnectionRequest request);

    /**
     * The WebSocket handshake as the guard sees it.
     *
     * @param path    request path
     * @param query   raw query string, or {@code null} when there is none
     * @param headers handshake headers; look them up with {@link #header(String)}, which ignores case
     */
    record ConnectionRequest(String path, @Nullable String query, Map<String, List<String>> headers) {

        public ConnectionRequest {
            Objects.requireNonNull(path, "path");
            headers = headers == null ? Map.of() : Map.copyOf(headers);
        }

        /** First value of the named header, ignoring case, or {@code null} when it is absent. */
        public @Nullable String header(String name) {
            for (var entry : headers.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
                    return entry.getValue().get(0);
                }
            }
            return null;
        }
    }

    sealed interface Decision permits Allow, Deny {
        static Decision allow() {
            return Allow.INSTANCE;
        }

        static Decision deny(String reason) {
            return new Deny(reason);
        }
    }

    record Allow() implements Decision {
        static final Allow INSTANCE = new Allow();
    }

    /**
     * @param reason why the connection was refused. It is logged on the server; the client only
     *               learns that the connection was refused.
     */
    record Deny(String reason) implements Decision {
        public Deny {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
