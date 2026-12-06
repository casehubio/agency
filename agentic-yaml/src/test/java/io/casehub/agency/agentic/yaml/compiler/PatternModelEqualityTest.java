package io.casehub.agency.agentic.yaml.compiler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import io.casehub.agency.orchestration.model.AgentModel;
import io.casehub.agency.orchestration.model.PatternModel;
import io.casehub.agency.orchestration.model.PatternModels;
import io.casehub.agency.orchestration.model.TerminationModel;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class PatternModelEqualityTest {

    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory())
        .findAndRegisterModules();

    static Stream<Arguments> patternTypes() {
        return Stream.of(
            Arguments.of("examples/equality/sequence.yaml",
                (Supplier<PatternModel>) () -> PatternModels.sequence()
                    .agents(AgentModel.worker("a1"), AgentModel.worker("a2"))
                    .build()),
            Arguments.of("examples/equality/debate.yaml",
                (Supplier<PatternModel>) () -> PatternModels.debate()
                    .agents(AgentModel.worker("debater1"), AgentModel.worker("debater2"))
                    .judge(AgentModel.worker("judge"))
                    .maxRounds(5)
                    .build()),
            Arguments.of("examples/equality/voting.yaml",
                (Supplier<PatternModel>) () -> PatternModels.voting()
                    .agents(AgentModel.worker("voter1"), AgentModel.worker("voter2"),
                            AgentModel.worker("voter3"))
                    .build()),
            Arguments.of("examples/equality/loop.yaml",
                (Supplier<PatternModel>) () -> PatternModels.loop()
                    .agents(AgentModel.worker("l1"))
                    .maxIterations(20)
                    .exitCondition(new TerminationModel.GoalReached("done == true"))
                    .build()),
            Arguments.of("examples/equality/parallel.yaml",
                (Supplier<PatternModel>) () -> PatternModels.parallel()
                    .agents(AgentModel.worker("p1"), AgentModel.worker("p2"))
                    .build())
        );
    }

    @ParameterizedTest
    @MethodSource("patternTypes")
    void yamlAndDslProduceEqualModels(String yamlFile, Supplier<PatternModel> dslBuilder)
            throws IOException {
        try (var input = getClass().getClassLoader().getResourceAsStream(yamlFile)) {
            assertThat(input).as("Test resource not found: %s", yamlFile).isNotNull();
            var definition = mapper.readValue(input, PatternDefinition.class);
            PatternModel fromYaml = PatternDefinitionMapper.map(definition);
            PatternModel fromDsl = dslBuilder.get();

            assertThat(fromYaml)
                .as("YAML-parsed and DSL-built models should be equal for %s", yamlFile)
                .isEqualTo(fromDsl);
        }
    }
}
