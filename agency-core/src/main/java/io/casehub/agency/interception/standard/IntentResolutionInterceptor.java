package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.AgentInterceptor;
import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;

public class IntentResolutionInterceptor implements AgentInterceptor {

    public static final String RESOLVED_INTENT = "resolvedIntent";
    public static final String RESOLVED_NAMESPACE = "resolvedNamespace";
    public static final String CONFIDENCE_BAND = "confidenceBand";
    public static final String CONFIDENCE_SCORE = "confidenceScore";

    private final IntentNormaliser normaliser;

    public IntentResolutionInterceptor(IntentNormaliser normaliser) {
        this.normaliser = normaliser;
    }

    @Override
    public InterceptResult intercept(InterceptContext ctx) {
        for (var namespace : ctx.namespaces()) {
            var resolution = normaliser.resolve(ctx.text(), namespace);
            if (resolution instanceof IntentResolution.Resolved resolved) {
                ctx.metadata().put(RESOLVED_INTENT, resolved.intent().name());
                ctx.metadata().put(RESOLVED_NAMESPACE, namespace);
                ctx.metadata().put(CONFIDENCE_BAND, resolved.confidence().band().name());
                ctx.metadata().put(CONFIDENCE_SCORE, resolved.confidence().score());
                return new InterceptResult.PassThrough();
            }
        }
        return new InterceptResult.PassThrough();
    }

    @Override
    public int priority() {
        return 100;
    }
}
