package io.casehub.agency.interception.standard;

import io.casehub.qhorus.api.spi.DispatchAdvisory;
import java.util.List;

@FunctionalInterface
public interface GovernanceDetection {
    List<DispatchAdvisory> detect(String text, String principalId);
}
