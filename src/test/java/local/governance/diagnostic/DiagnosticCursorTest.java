package local.governance.diagnostic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.UUID;
import local.governance.api.APIException;
import org.junit.jupiter.api.Test;

class DiagnosticCursorTest {

    @Test
    void roundTripsAndTreatsBlankAsFirstPage() {
        Instant createdAt = Instant.parse("2026-11-26T10:00:00Z");
        UUID id = UUID.randomUUID();

        DiagnosticCursor decoded = DiagnosticCursor.decode(DiagnosticCursor.encode(createdAt, id));

        assertEquals(new DiagnosticCursor(createdAt, id), decoded);
        assertNull(DiagnosticCursor.decode(null));
        assertNull(DiagnosticCursor.decode("  "));
    }

    @Test
    void rejectsMalformedCursors() {
        assertThrows(APIException.class, () -> DiagnosticCursor.decode("not-a-cursor"));
        assertThrows(APIException.class, () -> DiagnosticCursor.decode("2026-11-26T10:00:00Z|"));
    }
}
