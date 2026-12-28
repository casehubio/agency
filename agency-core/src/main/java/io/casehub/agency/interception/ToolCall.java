package io.casehub.agency.interception;

import java.util.Map;

public record ToolCall(String toolName, Map<String, Object> arguments) {}
