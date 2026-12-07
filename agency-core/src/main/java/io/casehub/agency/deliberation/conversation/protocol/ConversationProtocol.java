package io.casehub.agency.deliberation.conversation.protocol;

import io.casehub.agency.deliberation.conversation.ConversationState;
import io.casehub.agency.deliberation.protocol.CachingChannelProjector;
import io.casehub.qhorus.api.channel.ChannelProjector;
import io.casehub.qhorus.api.spi.ChannelProtocol;
import io.casehub.qhorus.api.spi.DispatchAdvisory;
import io.casehub.qhorus.api.spi.ProtocolContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@ApplicationScoped
public class ConversationProtocol implements ChannelProtocol {

    private final CachingChannelProjector<ConversationState> cache;
    private final ConversationRules defaultRules;

    @Inject
    public ConversationProtocol(ChannelProjector projector) {
        this(projector, ConversationRules.defaults(), true);
    }

    public ConversationProtocol(ChannelProjector projector,
                                ConversationRules defaultRules,
                                boolean cachingEnabled) {
        this.cache = cachingEnabled
                ? new CachingChannelProjector<>(Objects.requireNonNull(projector))
                : CachingChannelProjector.disabled(Objects.requireNonNull(projector));
        this.defaultRules = Objects.requireNonNull(defaultRules);
    }

    @Override
    public String protocolName() {
        return "CONVERSATION";
    }

    @Override
    public List<DispatchAdvisory> evaluate(ProtocolContext ctx) {
        ConversationRules rules = defaultRules.withOverrides(ctx.policyOverrides());
        Set<String> participants = new HashSet<>(ctx.protocolParticipants());

        DefaultConversationProjection projection = new DefaultConversationProjection();
        ConversationState state = cache.project(ctx.channelId(), projection,
                participants::equals, participants);

        return rules.evaluate(state, ctx);
    }
}
