package local.governance.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces the approved JSON content type and 16,384-byte request limit for API
 * mutations. A declared Content-Length is checked before the body is read; the
 * acceptance client always declares it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestSizeFilter extends OncePerRequestFilter {

    static final int MAX_BYTES = 16_384;

    private final ObjectMapper objectMapper;

    public RequestSizeFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        String method = request.getMethod();
        boolean authPath = path.startsWith("/api/v1/auth/");
        boolean mutation = path.startsWith("/api/")
                && ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method));

        if (mutation) {
            String contentType = request.getContentType();
            if (contentType == null || !contentType.toLowerCase().startsWith(MediaType.APPLICATION_JSON_VALUE)) {
                writeFailure(
                        request,
                        response,
                        path,
                        415,
                        "REQUEST_INVALID",
                        authPath
                                ? "Unsupported content type."
                                : "Use application/json.");
                return;
            }
            if (request.getContentLengthLong() > MAX_BYTES) {
                writeFailure(
                        request,
                        response,
                        path,
                        413,
                        "REQUEST_INVALID",
                        authPath
                                ? "Request too large."
                                : "Request body is too large.");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private void writeFailure(
            HttpServletRequest request,
            HttpServletResponse response,
            String path,
            int status,
            String code,
            String message) throws IOException {
        UUID correlationId = correlationId(request);
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(java.nio.charset.StandardCharsets.UTF_8.name());
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Correlation-Id", correlationId.toString());
        if (path.startsWith("/api/v1/auth/")) {
            objectMapper.writeValue(
                    response.getWriter(),
                    ApiResponse.error(code, message, new ApiErrorData(correlationId, null, null)));
            return;
        }
        response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message
                + "\",\"correlationId\":\"" + correlationId + "\"}");
    }

    private static UUID correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationFilter.ATTRIBUTE);
        return value instanceof UUID id ? id : UUID.randomUUID();
    }
}
