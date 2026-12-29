package io.casehub.agency.interception.standard;

import io.casehub.agency.interception.GateType;
import io.casehub.agency.interception.InterceptContext;
import io.casehub.agency.interception.InterceptResult;
import io.casehub.qhorus.api.spi.DispatchAdvisory;
import io.casehub.qhorus.api.spi.Severity;
import io.casehub.qhorus.api.spi.SuggestedAction;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GovernanceInterceptorTest {

    @Test
    void blockingPolicy_returnsGate() {
        var advisory = new DispatchAdvisory("governance:detect", Severity.WARNING,
            "Governance act detected", Map.of(), SuggestedAction.INVESTIGATE);
        var interceptor = new GovernanceInterceptor((text, principalId) -> List.of(advisory));

        var result = interceptor.intercept(context("transfer funds"));
        assertInstanceOf(InterceptResult.Gate.class, result);
        assertEquals(GateType.CONFIRMATION, ((InterceptResult.Gate) result).type());
    }

    @Test
    void advisoryPolicy_returnsAdvise() {
        var advisory = new DispatchAdvisory("governance:detect", Severity.ADVISORY,
            "Governance act logged", Map.of(), SuggestedAction.LOG);
        var interceptor = new GovernanceInterceptor((text, principalId) -> List.of(advisory));

        var result = interceptor.intercept(context("check balance"));
        assertInstanceOf(InterceptResult.Advise.class, result);
    }

    @Test
    void noActDetected_returnsPassThrough() {
        var interceptor = new GovernanceInterceptor((text, principalId) -> List.of());

        var result = interceptor.intercept(context("hello"));
        assertInstanceOf(InterceptResult.PassThrough.class, result);
    }

    @Test
    void priorityIs50() {
        var interceptor = new GovernanceInterceptor((text, principalId) -> List.of());
        assertEquals(50, interceptor.priority());
    }

    @Test
    void criticalSeverity_returnsReject() {
        var advisory = new DispatchAdvisory("governance:detect", Severity.CRITICAL,
                                            "Critical governance violation", Map.of(), SuggestedAction.ESCALATE);
        var interceptor = new GovernanceInterceptor((text, principalId) -> List.of(advisory));

        var result = interceptor.intercept(context("illegal transfer"));
        assertInstanceOf(InterceptResult.Reject.class, result);
        assertTrue(((InterceptResult.Reject) result).reason().contains("Critical governance violation"));
    }

    @Test
    void warningWithEscalate_returnsGate() {
        var advisory = new DispatchAdvisory("governance:detect", Severity.WARNING,
                                            "Escalation required", Map.of(), SuggestedAction.ESCALATE);
        var interceptor = new GovernanceInterceptor((text, principalId) -> List.of(advisory));

        var result = interceptor.intercept(context("large transfer"));
        assertInstanceOf(InterceptResult.Gate.class, result);
        assertEquals(GateType.CONFIRMATION, ((InterceptResult.Gate) result).type());
    }

    @Test
    void warningWithLog_returnsAdvise() {
        var advisory = new DispatchAdvisory("governance:detect", Severity.WARNING,
                                            "Logged for audit", Map.of(), SuggestedAction.LOG);
        var interceptor = new GovernanceInterceptor((text, principalId) -> List.of(advisory));

        var result = interceptor.intercept(context("routine transfer"));
        assertInstanceOf(InterceptResult.Advise.class, result);
    }


    private static InterceptContext context(String text) {
        return new InterceptContext(text, "trader-1", List.of("fsitrading"), Map.of());
    }
}
