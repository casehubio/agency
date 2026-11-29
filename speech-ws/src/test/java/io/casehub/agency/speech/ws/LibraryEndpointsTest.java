package io.casehub.agency.speech.ws;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * speech-ws is a library: every REST resource in it is exposed by every application that depends
 * on it. A diagnostic endpoint that calls the LLM on each request does not belong here; it lives
 * in speech-demo (casehubio/agency#559, F6).
 */
class LibraryEndpointsTest {

    @Test
    void theLibraryShipsNoDiagnosticEndpoint() throws IOException {
        Path classes = Path.of("target", "classes");
        assertThat(classes).as("compiled main classes").isDirectory();

        List<String> offenders;
        try (Stream<Path> files = Files.walk(classes)) {
            offenders = files.map(p -> classes.relativize(p).toString())
                    .filter(name -> name.endsWith(".class"))
                    .filter(name -> name.toLowerCase().contains("diagnostic"))
                    .toList();
        }

        assertThat(offenders).as("diagnostic classes compiled into speech-ws").isEmpty();
    }

    @Test
    void theOnlyRestResourceIsTheVoiceList() throws Exception {
        Path classes = Path.of("target", "classes");
        List<String> resources;
        try (Stream<Path> files = Files.walk(classes)) {
            resources = files.map(p -> classes.relativize(p).toString())
                    .filter(name -> name.endsWith(".class") && !name.contains("$"))
                    .map(name -> name.substring(0, name.length() - ".class".length()).replace('/', '.').replace('\\', '.'))
                    .filter(LibraryEndpointsTest::isRestResource)
                    .toList();
        }

        assertThat(resources).containsExactly(VoicesEndpoint.class.getName());
    }

    private static boolean isRestResource(String className) {
        try {
            return Class.forName(className, false, LibraryEndpointsTest.class.getClassLoader())
                    .isAnnotationPresent(jakarta.ws.rs.Path.class);
        } catch (ClassNotFoundException e) {
            // A class this module compiled must load from its own test classpath. Counting one
            // that does not as "not a resource" would let an endpoint slip past the check.
            throw new AssertionError("could not inspect " + className, e);
        }
    }
}
