package io.casehub.agency.agentic.yaml.compiler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class PatternDefinitionRoundTripTest {

    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory())
        .findAndRegisterModules();

    @ParameterizedTest
    @ValueSource(strings = {
        "patterns/sequence.yaml",
        "patterns/debate.yaml",
        "patterns/voting.yaml",
        "patterns/parallel.yaml",
        "patterns/loop.yaml",
        "patterns/conditional.yaml",
        "patterns/supervisor.yaml",
        "patterns/htn.yaml",
        "patterns/swarm.yaml"
    })
    void yamlRoundTripsWithJackson(String yamlPath) throws IOException {
        try (var input = getClass().getClassLoader().getResourceAsStream(yamlPath)) {
            assertThat(input).as("Test resource not found: %s", yamlPath).isNotNull();
            var definition = mapper.readValue(input, PatternDefinition.class);
            var serialised = mapper.writeValueAsString(definition);
            var reparsed = mapper.readValue(serialised, PatternDefinition.class);

            assertThat(reparsed).isEqualTo(definition);
        }
    }
}
