package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.AgentInterceptor;
import io.casehub.agency.interception.GateType;
import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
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
        if (highest.severity() == Severity.CRITICAL) {
            return new InterceptResult.Reject(highest.message(), Map.of("advisories", advisories));
        }
        if (highest.severity() == Severity.WARNING
            && (highest.suggestedAction() == SuggestedAction.INVESTIGATE
                || highest.suggestedAction() == SuggestedAction.ESCALATE)) {
            return new InterceptResult.Gate(GateType.CONFIRMATION,
                                            highest.message(), Map.of("advisories", advisories));
        }
        return new InterceptResult.Advise(highest);
    }

    @Override
    public int priority() {
        return 50;
    }

    @Override
    public boolean failOpen() {return false;}

}
