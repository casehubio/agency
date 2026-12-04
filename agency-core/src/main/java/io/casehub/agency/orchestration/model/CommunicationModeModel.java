package io.casehub.agency.orchestration.model;

public sealed interface CommunicationModeModel {
    record Stigmergy() implements CommunicationModeModel {}
    record DirectMessaging() implements CommunicationModeModel {}
    record Broadcast() implements CommunicationModeModel {}
    record GroupChannel() implements CommunicationModeModel {}
}
