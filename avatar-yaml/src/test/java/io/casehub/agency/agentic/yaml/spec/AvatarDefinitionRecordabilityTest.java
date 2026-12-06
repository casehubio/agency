package io.casehub.agency.agentic.yaml.spec;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.runtime.annotations.RecordableConstructor;
import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * {@code AvatarRecorder} receives an {@link AvatarDefinition} at build time, so Quarkus has to
 * write bytecode that rebuilds it. For a class with more than one public constructor Quarkus
 * cannot tell which to call unless one carries {@link RecordableConstructor}; it then falls back
 * to setters, which a record does not have, and the application build fails with "Cannot
 * serialise field ... as the property is read only".
 *
 * <p>The failure only shows up when a Quarkus application that uses the definition is built
 * (speech-demo), so this test checks the rule directly on every record the definition reaches.
 */
class AvatarDefinitionRecordabilityTest {

    @Test
    void everyRecordReachableFromAvatarDefinitionTellsQuarkusWhichConstructorToUse() {
        Set<String> ambiguous = new TreeSet<>();
        for (Class<?> record : recordsReachableFrom(AvatarDefinition.class)) {
            Constructor<?>[] constructors = record.getConstructors();
            long marked = java.util.Arrays.stream(constructors)
                    .filter(c -> c.isAnnotationPresent(RecordableConstructor.class))
                    .count();
            if (constructors.length != 1 && marked != 1) {
                ambiguous.add(record.getSimpleName() + " (" + constructors.length + " public constructors, "
                        + marked + " marked @RecordableConstructor)");
            }
        }
        assertThat(ambiguous)
                .as("records Quarkus cannot rebuild from recorded bytecode")
                .isEmpty();
    }

    private static Set<Class<?>> recordsReachableFrom(Class<?> start) {
        Set<Class<?>> seen = new LinkedHashSet<>();
        Deque<Type> pending = new ArrayDeque<>();
        pending.add(start);
        while (!pending.isEmpty()) {
            Type type = pending.poll();
            if (type instanceof ParameterizedType parameterized) {
                pending.add(parameterized.getRawType());
                pending.addAll(java.util.List.of(parameterized.getActualTypeArguments()));
            } else if (type instanceof Class<?> cls && cls.isRecord() && seen.add(cls)) {
                for (RecordComponent component : cls.getRecordComponents()) {
                    pending.add(component.getGenericType());
                }
            }
        }
        return seen;
    }
}
