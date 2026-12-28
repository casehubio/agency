package io.casehub.agency.interception;

import io.casehub.qhorus.api.spi.DispatchAdvisory;
import java.util.Map;

public sealed interface InterceptResult {
    record Execute(ToolCall call, Map<String, Object> evidence) implements InterceptResult {}
    record Gate(GateType type, String reason, Map<String, Object> evidence) implements InterceptResult {}
    record Reject(String reason, Map<String, Object> evidence) implements InterceptResult {}
    record Advise(DispatchAdvisory advisory) implements InterceptResult {}
    record PassThrough() implements InterceptResult {}
}
