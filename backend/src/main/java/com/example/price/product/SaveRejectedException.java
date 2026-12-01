package com.example.price.product;

import java.util.List;

/**
 * The batch was rejected; thrown inside the transaction so that everything rolls back.
 * {@link Kind#VALIDATION} and {@link Kind#CONFLICT} are business outcomes the user can fix and retry.
 */
public class SaveRejectedException extends RuntimeException {

    public enum Kind { VALIDATION, CONFLICT, KEY_REUSED }

    private final Kind kind;
    private final List<ValidationError> errors;

    public SaveRejectedException(Kind kind, List<ValidationError> errors) {
        super(kind + ": " + errors.size() + " error(s)");
        this.kind = kind;
        this.errors = List.copyOf(errors);
    }

    public Kind kind() { return kind; }
    public List<ValidationError> errors() { return errors; }
}
