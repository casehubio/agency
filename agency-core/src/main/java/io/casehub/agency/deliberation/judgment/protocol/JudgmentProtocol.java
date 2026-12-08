package io.casehub.agency.deliberation.judgment.protocol;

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
public class JudgmentProtocol implements ChannelProtocol {

    private final CachingChannelProjector<JudgmentState> cache;
    private final JudgmentRules defaultRules;

    @Inject
    public JudgmentProtocol(ChannelProjector projector) {
        this(projector, JudgmentRules.defaults(), true);
    }

    public JudgmentProtocol(ChannelProjector projector,
                            JudgmentRules defaultRules,
                            boolean cachingEnabled) {
        this.cache = cachingEnabled
                ? new CachingChannelProjector<>(Objects.requireNonNull(projector))
                : CachingChannelProjector.disabled(Objects.requireNonNull(projector));
        this.defaultRules = Objects.requireNonNull(defaultRules);
    }

    @Override
    public String protocolName() {
        return "JUDGMENT";
    }

    @Override
    public List<DispatchAdvisory> evaluate(ProtocolContext ctx) {
        JudgmentRules rules = defaultRules.withOverrides(ctx.policyOverrides());
        Set<String> reviewers = new HashSet<>(ctx.protocolParticipants());

        JudgmentAgreementPolicy policy = rules.resolveAgreementPolicy(reviewers.size());
        JudgmentProjection projection = new JudgmentProjection(reviewers, policy);
        JudgmentState state = cache.project(ctx.channelId(), projection,
                reviewers::equals, reviewers);

        if (state.outcome().isTerminal()) {
            cache.evict(ctx.channelId());
        }

        return rules.evaluate(state, ctx);
    }
}
