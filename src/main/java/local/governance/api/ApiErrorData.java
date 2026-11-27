package local.governance.api;

import java.util.List;
import java.util.UUID;

/**
 * Diagnostic payload carried in {@link ApiResponse#data()} for authentication
 * failures.
 */
public record ApiErrorData(
        UUID correlationId,
        Integer retryAfterSeconds,
        List<APIException.FieldError> fieldErrors) {
}
