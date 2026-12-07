package io.casehub.agency.deliberation.protocol;

import io.casehub.qhorus.api.channel.ChannelProjector;
import io.casehub.qhorus.api.spi.ChannelProjection;
import io.casehub.qhorus.api.spi.ProjectionResult;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

public class CachingChannelProjector<S> {

    private final ChannelProjector projector;
    private final boolean cachingEnabled;
    private final ConcurrentHashMap<UUID, CachedProjection<S>> cache;

    public CachingChannelProjector(ChannelProjector projector) {
        this.projector = Objects.requireNonNull(projector);
        this.cachingEnabled = true;
        this.cache = new ConcurrentHashMap<>();
    }

    private CachingChannelProjector(ChannelProjector projector, boolean cachingEnabled) {
        this.projector = Objects.requireNonNull(projector);
        this.cachingEnabled = cachingEnabled;
        this.cache = cachingEnabled ? new ConcurrentHashMap<>() : null;
    }

    public static <S> CachingChannelProjector<S> disabled(ChannelProjector projector) {
        return new CachingChannelProjector<>(projector, false);
    }

    public S project(UUID channelId, ChannelProjection<S> projection,
                     Predicate<Object> participantMatcher, Object participants) {
        if (!cachingEnabled) {
            return projector.project(channelId, projection).state();
        }

        CachedProjection<S> cached = cache.get(channelId);
        ProjectionResult<S> result;

        if (cached != null && participantMatcher.test(cached.participants())) {
            result = projector.project(channelId, projection, cached.result());
        } else {
            result = projector.project(channelId, projection);
        }

        cache.put(channelId, new CachedProjection<>(result, participants));
        return result.state();
    }

    public void evict(UUID channelId) {
        if (cache != null) {
            cache.remove(channelId);
        }
    }

    record CachedProjection<S>(ProjectionResult<S> result, Object participants) {}
}
