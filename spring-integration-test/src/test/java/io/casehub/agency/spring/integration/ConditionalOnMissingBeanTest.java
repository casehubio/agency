package io.casehub.agency.spring.integration;

import io.casehub.agency.governance.attestation.AttestationIntent;
import io.casehub.agency.governance.attestation.AttestationIntentWriter;
import io.casehub.agency.governance.attestation.NoOpAttestationIntentWriter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestMockConfiguration.class, ConditionalOnMissingBeanTest.OverrideConfiguration.class})
class ConditionalOnMissingBeanTest {

    @Autowired
    private ApplicationContext context;

    @TestConfiguration
    static class OverrideConfiguration {
        @Bean
        AttestationIntentWriter customAttestationIntentWriter() {
            return (intent, tenancyId) -> {};
        }
    }

    @Test
    void consumerProvidedBeanOverridesDefault() {
        final var writer = context.getBean(AttestationIntentWriter.class);
        assertThat(writer).isNotInstanceOf(NoOpAttestationIntentWriter.class);
    }
}
