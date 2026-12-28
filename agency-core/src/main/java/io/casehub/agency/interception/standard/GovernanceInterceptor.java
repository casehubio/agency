package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.*;
import io.casehub.qhorus.api.spi.Severity;
import io.casehub.qhorus.api.spi.SuggestedAction;

import java.util.Map;

public class GovernanceInterceptor implements AgentInterceptor {

    private final GovernanceDetection detection;

    public GovernanceInterceptor(GovernanceDetection detection) {
        this.detection = detection;
    }

    @Override
    public InterceptResult intercept(InterceptContext ctx) {
        var advisories = detection.detect(ctx.text(), ctx.principalId());
        if (advisories.isEmpty()) {
            return new InterceptResult.PassThrough();
        }
        var highest = advisories.stream()
            .max((a, b) -> a.severity().compareTo(b.severity()))
            .orElseThrow();
        if (highest.severity() == Severity.WARNING && highest.suggestedAction() == SuggestedAction.INVESTIGATE) {
            return new InterceptResult.Gate(GateType.CONFIRMATION,
                highest.message(), Map.of("advisories", advisories));
        }
        return new InterceptResult.Advise(highest);
    }

    @Override
    public int priority() {
        return 50;
    }
}
