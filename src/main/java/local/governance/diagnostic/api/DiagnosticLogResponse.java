package local.governance.diagnostic.api;

import java.time.Instant;
import java.util.UUID;

public record DiagnosticLogResponse(
        UUID id,
        String level,
        String source,
        String code,
        String message,
        String detail,
        UUID traceId,
        String requestPath,
        Instant createdAt) {}
