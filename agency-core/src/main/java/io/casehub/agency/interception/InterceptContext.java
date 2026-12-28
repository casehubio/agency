package io.casehub.agency.interception;

import java.util.List;
import java.util.Map;

public record InterceptContext(
    String text,
    String principalId,
    List<String> namespaces,
    Map<String, Object> metadata
) {}
