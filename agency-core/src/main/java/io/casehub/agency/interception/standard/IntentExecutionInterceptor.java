package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.AgentInterceptor;
import io.casehub.agency.interception.GateType;
import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
import io.casehub.agency.interception.ToolCall;
import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;
import io.casehub.platform.api.nlp.ToolMappingRegistry;

import java.util.LinkedHashMap;
import java.util.Map;

import static io.casehub.agency.interception.standard.IntentResolutionInterceptor.*;

public class IntentExecutionInterceptor implements AgentInterceptor {

    private final ToolMappingRegistry toolRegistry;

    public IntentExecutionInterceptor(ToolMappingRegistry toolRegistry) {
        this.toolRegistry = toolRegistry;
    }

    @Override
    public InterceptResult intercept(InterceptContext ctx) {
        var intentName = (String) ctx.metadata().get(RESOLVED_INTENT);
        if (intentName == null) {
            return new InterceptResult.PassThrough();
        }

        var namespace = (String) ctx.metadata().get(RESOLVED_NAMESPACE);
        var bandName = (String) ctx.metadata().get(CONFIDENCE_BAND);
        var score = ctx.metadata().get(CONFIDENCE_SCORE);
        var band = bandName != null ? ConfidenceBand.valueOf(bandName) : ConfidenceBand.CONFIRM;

        return switch (band) {
            case AUTO_EXECUTE -> namespace != null
                    ? toolRegistry.resolve(intentName, namespace)
                        .map(mapping -> (InterceptResult) new InterceptResult.Execute(
                            new ToolCall(mapping.toolName(), new LinkedHashMap<>(mapping.fieldMappings())),
                            Map.of("intent", intentName, "confidence", score != null ? score : 0.0)))
                        .orElse(new InterceptResult.PassThrough())
                    : new InterceptResult.PassThrough();
            case CONFIRM -> new InterceptResult.Gate(
                    GateType.CONFIRMATION,
                    "Confirm intent: " + intentName,
                    Map.of("intent", intentName, "confidence", score != null ? score : 0.0));
            case ESCALATE -> new InterceptResult.PassThrough();
        };
    }

    @Override
    public int priority() {
        return 200;
    }
}
