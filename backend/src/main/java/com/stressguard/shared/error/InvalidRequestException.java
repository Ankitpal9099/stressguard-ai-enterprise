package com.stressguard.shared.error;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * A request that is well-formed but breaks rules that a single field annotation cannot express (for example
 * "a measured record needs a device"). It is answered exactly like a failed bean validation: HTTP 400, code
 * VALIDATION_FAILED and a list of {field, message}, so a client has one error shape to handle.
 */
public class InvalidRequestException extends ApiException {

    private final List<Map<String, String>> errors;

    public InvalidRequestException(List<Map<String, String>> errors) {
        super(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request is not valid");
        this.errors = List.copyOf(errors);
    }

    public List<Map<String, String>> errors() {
        return errors;
    }

    /** Collects problems while a request is checked, then throws them all at once. */
    public static final class Collector {
        private final List<Map<String, String>> errors = new ArrayList<>();

        public void add(String field, String message) {
            errors.add(Map.of("field", field, "message", message));
        }

        public boolean isEmpty() {
            return errors.isEmpty();
        }

        public void throwIfAny() {
            if (!errors.isEmpty()) {
                throw new InvalidRequestException(errors);
            }
        }
    }
}
