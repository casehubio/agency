package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;
import java.util.List;

public sealed interface DecompositionModel {
    record Identity() implements DecompositionModel {}
    record Static(List<DecompositionMethodModel> methods) implements DecompositionModel {
        public Static { methods = List.copyOf(methods); }
    }
    record Llm(int maxDepth) implements DecompositionModel {}
    record Hybrid(List<DecompositionMethodModel> staticMethods, int maxDepth,
                  @Nullable String staticFailureHint) implements DecompositionModel {
        public Hybrid { staticMethods = List.copyOf(staticMethods); }
    }
    record CapabilityDependency() implements DecompositionModel {}
    record Heuristic(String heuristicRef) implements DecompositionModel {}
    record ForwardReasoning() implements DecompositionModel {}
    record Goap() implements DecompositionModel {}
}
