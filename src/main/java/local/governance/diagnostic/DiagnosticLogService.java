package local.governance.diagnostic;

import jakarta.servlet.http.HttpServletRequest;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import local.governance.config.GovernanceProperties;
import local.governance.diagnostic.DiagnosticLogRepository.Row;
import local.governance.diagnostic.api.DiagnosticCountsResponse;
import local.governance.diagnostic.api.DiagnosticLogPageResponse;
import local.governance.diagnostic.api.DiagnosticLogResponse;
import local.governance.security.AppUserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Captures warnings and errors into a private, per-account diagnostic log.
 *
 * <p>Writing is best-effort: a diagnostics failure must never turn into a
 * second failure for the request being handled. The original exception is
 * still logged through SLF4J by the caller.
 */
@Service
public class DiagnosticLogService {

    private static final Logger log = LoggerFactory.getLogger(DiagnosticLogService.class);

    private static final int MAX_SOURCE = 120;
    private static final int MAX_CODE = 120;
    private static final int MAX_MESSAGE = 1_000;
    private static final int MAX_DETAIL = 16_000;
    private static final int MAX_PATH = 512;
    private static final int MAX_PAGE_SIZE = 200;

    private static final Pattern BEARER = Pattern.compile(
            "(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+");
    private static final Pattern ARG_TOKEN = Pattern.compile(
            "arg_(?:gw|hook|join)_[A-Za-z0-9._~+/=-]+");
    private static final Pattern PROVIDER_TOKEN = Pattern.compile(
            "(?i)\\b(?:sk|pk|lsv2)-[A-Za-z0-9._~+/=-]{8,}");

    private final DiagnosticLogRepository repository;
    private final AppUserService users;
    private final GovernanceProperties properties;
    private final Clock clock;

    public DiagnosticLogService(
            DiagnosticLogRepository repository,
            AppUserService users,
            GovernanceProperties properties,
            Clock clock) {
        this.repository = repository;
        this.users = users;
        this.properties = properties;
        this.clock = clock;
    }

    public void warn(
            String source,
            String code,
            String message,
            Throwable error,
            UUID scopeId,
            UUID traceId,
            String requestPath) {
        record(DiagnosticLevel.WARN, source, code, message, error, scopeId, traceId, requestPath);
    }

    public void error(
            String source,
            String code,
            String message,
            Throwable error,
            UUID scopeId,
            UUID traceId,
            String requestPath) {
        record(DiagnosticLevel.ERROR, source, code, message, error, scopeId, traceId, requestPath);
    }

    /**
     * Persists one diagnostic entry. Never throws.
     */
    public void record(
            DiagnosticLevel level,
            String source,
            String code,
            String message,
            Throwable error,
            UUID scopeId,
            UUID traceId,
            String requestPath) {
        if (level == null) {
            return;
        }
        try {
            Instant now = clock.instant();
            String cleanedMessage = truncate(clean(message), MAX_MESSAGE);
            String cleanedSource = truncate(clean(source), MAX_SOURCE);
            repository.insert(new Row(
                    UUID.randomUUID(),
                    scopeId,
                    level.name(),
                    cleanedSource == null ? "unknown" : cleanedSource,
                    truncate(clean(code), MAX_CODE),
                    cleanedMessage == null ? "No message was recorded." : cleanedMessage,
                    truncate(clean(detail(error)), MAX_DETAIL),
                    traceId,
                    truncate(clean(requestPath), MAX_PATH),
                    now));
        } catch (RuntimeException failure) {
            // Diagnostics are advisory. A failed insert must not change the
            // outcome of the guarded or monitored request.
            log.warn("diagnostic log could not be written", failure);
        }
    }

    /**
     * Resolves the scope for a request: first the runtime-credential scope the
     * controller recorded, then the authenticated human session.
     */
    public UUID requestScope(HttpServletRequest request) {
        UUID scope = DiagnosticContext.scope(request);
        return scope != null ? scope : users.currentScopeIdOrNull();
    }

    public DiagnosticLogPageResponse logs(
            HttpServletRequest request,
            String rawLevel,
            String rawCursor,
            int requestedLimit) {
        UUID scope = users.requireScopeId();
        DiagnosticLevel level = DiagnosticLevel.parse(rawLevel);
        DiagnosticCursor cursor = DiagnosticCursor.decode(rawCursor);
        int limit = Math.max(1, Math.min(requestedLimit, MAX_PAGE_SIZE));

        Instant beforeAt = cursor == null ? null : cursor.createdAt();
        UUID beforeId = cursor == null ? null : cursor.id();
        List<Row> rows = repository.page(scope, level, beforeAt, beforeId, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<Row> page = hasMore ? rows.subList(0, limit) : rows;

        String nextCursor = null;
        if (hasMore && !page.isEmpty()) {
            Row last = page.get(page.size() - 1);
            nextCursor = DiagnosticCursor.encode(last.createdAt(), last.id());
        }
        DiagnosticCountsResponse counts = cursor == null ? counts(scope) : null;
        return new DiagnosticLogPageResponse(
                page.stream().map(DiagnosticLogService::response).toList(),
                nextCursor,
                counts);
    }

    private DiagnosticCountsResponse counts(UUID scope) {
        DiagnosticLogRepository.Counts counts = repository.counts(scope);
        return new DiagnosticCountsResponse(counts.warn(), counts.error());
    }

    @Scheduled(fixedDelay = 3_600_000L, initialDelay = 60_000L)
    public void cleanup() {
        try {
            GovernanceProperties.DiagnosticsProperties settings = properties.getDiagnostics();
            repository.deleteOlderThan(clock.instant().minus(Duration.ofDays(settings.getRetentionDays())));
            repository.trimToMaximum(settings.getMaxEntriesPerScope());
        } catch (RuntimeException exception) {
            log.warn("diagnostic log retention cleanup failed", exception);
        }
    }

    private static DiagnosticLogResponse response(Row row) {
        return new DiagnosticLogResponse(
                row.id(),
                row.level(),
                row.source(),
                row.code(),
                row.message(),
                row.detail(),
                row.traceId(),
                row.requestPath(),
                row.createdAt());
    }

    private static String detail(Throwable error) {
        if (error == null) {
            return null;
        }
        StringWriter buffer = new StringWriter();
        try (PrintWriter writer = new PrintWriter(buffer)) {
            error.printStackTrace(writer);
        }
        return buffer.toString();
    }

    private static String clean(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String cleaned = sanitizeUnicode(value);
        cleaned = BEARER.matcher(cleaned).replaceAll("$1[REDACTED]");
        cleaned = ARG_TOKEN.matcher(cleaned).replaceAll("[REDACTED_CREDENTIAL]");
        cleaned = PROVIDER_TOKEN.matcher(cleaned).replaceAll("[REDACTED_CREDENTIAL]");
        return cleaned.strip();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "…";
    }

    /**
     * PostgreSQL text cannot store NUL bytes or unpaired surrogates. Replace
     * them while keeping ordinary newlines so a stored stack trace stays
     * readable.
     */
    private static String sanitizeUnicode(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index += 1) {
            char value = text.charAt(index);
            if (Character.isHighSurrogate(value)) {
                if (index + 1 < text.length() && Character.isLowSurrogate(text.charAt(index + 1))) {
                    builder.append(value).append(text.charAt(index + 1));
                    index += 1;
                } else {
                    builder.append('\uFFFD');
                }
            } else if (Character.isLowSurrogate(value)) {
                builder.append('\uFFFD');
            } else if (value == '\u0000'
                    || (Character.isISOControl(value)
                            && value != '\t'
                            && value != '\n'
                            && value != '\r')) {
                builder.append('\uFFFD');
            } else {
                builder.append(value);
            }
        }
        return builder.toString();
    }
}
