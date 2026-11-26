package local.governance.diagnostic;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import local.governance.api.APIException;

/**
 * Keyset cursor for the diagnostic console: the last row the client received.
 */
public record DiagnosticCursor(Instant createdAt, UUID id) {

    public static String encode(Instant createdAt, UUID id) {
        return OffsetDateTime.ofInstant(createdAt, java.time.ZoneOffset.UTC) + "|" + id;
    }

    public static DiagnosticCursor decode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            int split = value.lastIndexOf('|');
            if (split <= 0 || split == value.length() - 1) {
                throw invalid();
            }
            Instant createdAt = OffsetDateTime.parse(value.substring(0, split)).toInstant();
            UUID id = UUID.fromString(value.substring(split + 1));
            return new DiagnosticCursor(createdAt, id);
        } catch (RuntimeException exception) {
            throw invalid();
        }
    }

    private static APIException invalid() {
        return new APIException("REQUEST_INVALID", "Check the request and try again.");
    }
}
