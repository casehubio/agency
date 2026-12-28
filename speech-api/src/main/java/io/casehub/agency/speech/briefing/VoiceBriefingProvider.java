package io.casehub.agency.speech.briefing;

import io.cloudevents.CloudEvent;

public interface VoiceBriefingProvider {
    boolean handles(CloudEvent event);
    BriefingContent assemble(CloudEvent event, BriefingContext ctx);
}
