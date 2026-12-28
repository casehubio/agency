package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.*;
import io.casehub.platform.api.nlp.*;

import java.util.LinkedHashMap;
import java.util.Map;

public class ReflexInterceptor implements AgentInterceptor {

    private final IntentNormaliser normaliser;
    private final ToolMappingRegistry toolRegistry;

    public ReflexInterceptor(IntentNormaliser normaliser, ToolMappingRegistry toolRegistry) {
        this.normaliser = normaliser;
        this.toolRegistry = toolRegistry;
    }

    @Override
    public InterceptResult intercept(InterceptContext ctx) {
        for (var namespace : ctx.namespaces()) {
            var resolution = normaliser.resolve(ctx.text(), namespace);
            switch (resolution) {
                case IntentResolution.Resolved resolved -> {
                    return switch (resolved.confidence().band()) {
                        case AUTO_EXECUTE -> toolRegistry.resolve(resolved.intent().name(), namespace)
                            .map(mapping -> (InterceptResult) new InterceptResult.Execute(
                                new ToolCall(mapping.toolName(), new LinkedHashMap<>(mapping.fieldMappings())),
                                Map.of("intent", resolved.intent().name(),
                                       "confidence", resolved.confidence().score())))
                            .orElse(new InterceptResult.PassThrough());
                        case CONFIRM -> new InterceptResult.Gate(
                            GateType.CONFIRMATION,
                            "Confirm intent: " + resolved.intent().name(),
                            Map.of("intent", resolved.intent().name(),
                                   "confidence", resolved.confidence().score()));
                        case ESCALATE -> new InterceptResult.PassThrough();
                    };
                }
                case IntentResolution.Ambiguous ignored -> {
                    return new InterceptResult.PassThrough();
                }
                case IntentResolution.Composed ignored -> {
                    return new InterceptResult.PassThrough();
                }
                case IntentResolution.Unresolved ignored -> {}
                case IntentResolution.OutOfScope ignored -> {}
            }
        }
        return new InterceptResult.PassThrough();
    }

    @Override
    public int priority() {
        return 100;
    }
}
