package local.governance.authentication.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import local.governance.api.APIException;
import local.governance.api.ApiErrorData;
import local.governance.api.ApiResponse;
import local.governance.api.CorrelationFilter;
import local.governance.security.SessionContextController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Authentication endpoints use the shared {@code CODE/MESSAGE/DATA} envelope
 * for both success and failure responses. Other APIs keep their existing
 * contract.
 */
@RestControllerAdvice(assignableTypes = {AuthenticationController.class, SessionContextController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AuthenticationErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(AuthenticationErrorHandler.class);

    @ExceptionHandler(APIException.class)
    public ResponseEntity<ApiResponse<ApiErrorData>> handle(
            APIException exception,
            HttpServletRequest request) {
        return response(
                exception.status(),
                exception.code(),
                exception.getMessage(),
                exception.retryAfterSeconds(),
                exception.fieldErrors().isEmpty() ? null : exception.fieldErrors(),
                request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<ApiErrorData>> malformed(HttpServletRequest request) {
        return response(
                HttpStatus.BAD_REQUEST,
                "REQUEST_INVALID",
                "Invalid request.",
                null,
                null,
                request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<ApiErrorData>> unsupportedMediaType(
            HttpServletRequest request) {
        return response(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "REQUEST_INVALID",
                "Unsupported content type.",
                null,
                null,
                request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<ApiErrorData>> methodNotAllowed(
            HttpServletRequest request) {
        return response(
                HttpStatus.METHOD_NOT_ALLOWED,
                "REQUEST_INVALID",
                "Method not allowed.",
                null,
                null,
                request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<ApiErrorData>> unexpected(
            Exception exception,
            HttpServletRequest request) {
        log.error("unhandled authentication failure", exception);
        return response(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                "Internal server error. Try again later.",
                null,
                null,
                request);
    }

    private static ResponseEntity<ApiResponse<ApiErrorData>> response(
            HttpStatus status,
            String code,
            String message,
            Integer retryAfterSeconds,
            java.util.List<APIException.FieldError> fieldErrors,
            HttpServletRequest request) {
        UUID correlationId = correlationId(request);
        ApiErrorData data = new ApiErrorData(correlationId, retryAfterSeconds, fieldErrors);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CACHE_CONTROL, "no-store");
        headers.set("X-Correlation-Id", correlationId.toString());
        if (retryAfterSeconds != null) {
            headers.set(HttpHeaders.RETRY_AFTER, retryAfterSeconds.toString());
        }
        return new ResponseEntity<>(
                ApiResponse.error(code, message, data),
                headers,
                status);
    }

    private static UUID correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationFilter.ATTRIBUTE);
        return value instanceof UUID id ? id : UUID.randomUUID();
    }
}
