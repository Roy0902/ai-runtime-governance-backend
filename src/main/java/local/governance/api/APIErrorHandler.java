package local.governance.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import local.governance.diagnostic.DiagnosticLevel;
import local.governance.diagnostic.DiagnosticLogService;
import local.governance.diagnostic.DiagnosticSeverities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class APIErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(APIErrorHandler.class);

    private final DiagnosticLogService diagnostics;

    public APIErrorHandler(DiagnosticLogService diagnostics) {
        this.diagnostics = diagnostics;
    }

    @ExceptionHandler(APIException.class)
    public ResponseEntity<FailureResponse> handle(APIException exception, HttpServletRequest request) {
        DiagnosticLevel level = DiagnosticSeverities.forHttpStatus(
                exception.status().value(), exception.code());
        if (level != null) {
            diagnostics.record(
                    level,
                    "api",
                    exception.code(),
                    exception.getMessage(),
                    null,
                    diagnostics.requestScope(request),
                    null,
                    request.getRequestURI());
        }
        return response(exception, request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<FailureResponse> malformed(HttpServletRequest request) {
        return response(new APIException("REQUEST_INVALID", "Check the request and try again."), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<FailureResponse> unsupportedMediaType(HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CACHE_CONTROL, "no-store");
        return new ResponseEntity<>(
                new FailureResponse("REQUEST_INVALID", "Use application/json.", correlationId(request), null, null),
                headers,
                415);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Void> methodNotAllowed() {
        return ResponseEntity.status(405).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<FailureResponse> missingRoute(HttpServletRequest request) {
        return response(new APIException("NOT_FOUND", "We couldn't find that item."), request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<FailureResponse> unexpected(Exception exception, HttpServletRequest request) {
        log.error("unhandled request failure", exception);
        diagnostics.error(
                "api",
                "INTERNAL_ERROR",
                exception.getMessage(),
                exception,
                diagnostics.requestScope(request),
                null,
                request.getRequestURI());
        return response(new APIException("INTERNAL_ERROR", "Something went wrong. Try again."), request);
    }

    private ResponseEntity<FailureResponse> response(APIException exception, HttpServletRequest request) {
        UUID correlationId = correlationId(request);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CACHE_CONTROL, "no-store");
        headers.set("X-Correlation-Id", correlationId.toString());
        if (exception.retryAfterSeconds() != null) {
            headers.set(HttpHeaders.RETRY_AFTER, exception.retryAfterSeconds().toString());
        }
        FailureResponse body = new FailureResponse(
                exception.code(),
                exception.getMessage(),
                correlationId,
                exception.retryAfterSeconds(),
                exception.fieldErrors().isEmpty() ? null : exception.fieldErrors());
        return new ResponseEntity<>(body, headers, exception.status());
    }

    private UUID correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationFilter.ATTRIBUTE);
        return value instanceof UUID id ? id : UUID.randomUUID();
    }
}
