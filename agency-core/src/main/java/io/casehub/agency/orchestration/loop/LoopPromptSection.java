package io.casehub.agency.orchestration.loop;

import io.casehub.platform.api.handler.Handler;

@FunctionalInterface
public interface LoopPromptSection extends Handler<DecisionContext, String> {
    String contribute(DecisionContext context);

    @Override
    default String handle(DecisionContext context) {
        return contribute(context);
    }
}
