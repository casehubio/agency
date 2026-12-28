package io.casehub.agency.interception;

import io.casehub.qhorus.api.spi.DispatchAdvisory;
import java.util.List;

public record ChainResult(
    InterceptResult terminal,
    List<DispatchAdvisory> advisories
) {}
