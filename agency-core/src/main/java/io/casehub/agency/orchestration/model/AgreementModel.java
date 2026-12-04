package io.casehub.agency.orchestration.model;

public sealed interface AgreementModel {
    record Unanimous() implements AgreementModel {}
    record Majority() implements AgreementModel {}
    record Threshold(int minAgreements) implements AgreementModel {}
}
