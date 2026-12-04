package io.casehub.agency.orchestration.model;

import java.util.Objects;

public record ValidationError(String field, String message) {
    public ValidationError {
        Objects.requireNonNull(field);
        Objects.requireNonNull(message);
    }
}
