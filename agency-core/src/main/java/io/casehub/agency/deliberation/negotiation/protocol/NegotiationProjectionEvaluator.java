package io.casehub.agency.deliberation.negotiation.protocol;

import io.casehub.agency.deliberation.negotiation.AcceptancePolicy;
import io.casehub.agency.deliberation.negotiation.NegotiationProjection;
import io.casehub.agency.deliberation.negotiation.NegotiationState;
import io.casehub.agency.deliberation.protocol.CachingChannelProjector;
import io.casehub.agency.deliberation.protocol.ProtocolStateEvaluator;
import io.casehub.qhorus.api.channel.ChannelProjector;
import io.casehub.qhorus.api.spi.DispatchAdvisory;
import io.casehub.qhorus.api.spi.ProtocolContext;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class NegotiationProjectionEvaluator implements ProtocolStateEvaluator {

    private final CachingChannelProjector<NegotiationState> cache;
    private final NegotiationRules defaultRules;

    public NegotiationProjectionEvaluator(ChannelProjector projector,
                                          NegotiationRules defaultRules,
                                          boolean cachingEnabled) {
        this.cache = cachingEnabled
                ? new CachingChannelProjector<>(projector)
                : CachingChannelProjector.disabled(projector);
        this.defaultRules = Objects.requireNonNull(defaultRules);
    }

    @Override
    public List<DispatchAdvisory> evaluate(ProtocolContext ctx) {
        NegotiationRules rules = defaultRules.withOverrides(ctx.policyOverrides());
        Set<String> parties = new HashSet<>(ctx.protocolParticipants());
        AcceptancePolicy policy = rules.resolveAcceptancePolicy(parties.size());

        NegotiationProjection projection = new NegotiationProjection(parties, policy);
        NegotiationState state = cache.project(ctx.channelId(), projection,
                parties::equals, parties);

        if (state.outcome().isTerminal()) {
            cache.evict(ctx.channelId());
        }

        return rules.evaluate(state, ctx);
    }
}
