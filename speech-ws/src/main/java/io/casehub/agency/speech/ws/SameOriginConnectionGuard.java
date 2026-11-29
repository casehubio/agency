package io.casehub.agency.speech.ws;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The guard used when the application supplies none. It refuses a browser connection whose
 * {@code Origin} is neither the host that served the socket nor one of the configured extra
 * origins, which is what stops another site's page from driving the avatar through a visitor's
 * browser.
 *
 * <p>A request with no {@code Origin} header is allowed: browsers always send one on a WebSocket
 * handshake, so its absence means a non-browser client, which this check has nothing to say
 * about. <strong>This guard does not authenticate.</strong> An application that must know who is
 * connecting supplies its own {@link SpeechConnectionGuard}.
 */
public final class SameOriginConnectionGuard implements SpeechConnectionGuard {

    private final Set<String> allowedOrigins;

    /**
     * @param allowedOrigins additional origins to accept, as the browser sends them
     *                       (for example {@code https://app.example.com}); compared ignoring case
     *                       and any trailing slash
     */
    public SameOriginConnectionGuard(Set<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins.stream()
                .map(SameOriginConnectionGuard::normalise)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Decision check(ConnectionRequest request) {
        String origin = request.header("Origin");
        if (origin == null) {
            return Decision.allow();
        }
        if (allowedOrigins.contains(normalise(origin))) {
            return Decision.allow();
        }
        String host = request.header("Host");
        if (host != null && host.equalsIgnoreCase(authorityOf(origin))) {
            return Decision.allow();
        }
        return Decision.deny("cross-origin WebSocket handshake: Origin does not match Host and is not an allowed origin");
    }

    /** {@code host[:port]} of an origin, or {@code null} when the origin cannot be parsed (including "null"). */
    private static String authorityOf(String origin) {
        try {
            return URI.create(origin.strip()).getAuthority();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String normalise(String origin) {
        String value = origin.strip().toLowerCase(Locale.ROOT);
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
