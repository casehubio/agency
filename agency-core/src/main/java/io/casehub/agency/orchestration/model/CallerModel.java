package io.casehub.agency.orchestration.model;

import java.util.List;

public sealed interface CallerModel {
    record Single(String callerName) implements CallerModel {}
    record FanOut(List<String> callerNames, AgreementModel agreement) implements CallerModel {
        public FanOut { callerNames = List.copyOf(callerNames); }
    }
    record EscalationChain(List<String> callerNames) implements CallerModel {
        public EscalationChain { callerNames = List.copyOf(callerNames); }
    }
}
