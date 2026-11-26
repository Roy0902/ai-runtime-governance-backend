package local.governance.diagnostic;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import local.governance.config.GovernanceProperties;
import local.governance.diagnostic.DiagnosticLogRepository.Counts;
import local.governance.diagnostic.DiagnosticLogRepository.Row;
import local.governance.security.AppUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DiagnosticLogServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");

    private final UUID scopeId = UUID.randomUUID();
    private final UUID traceId = UUID.randomUUID();

    private DiagnosticLogRepository repository;
    private AppUserService users;
    private DiagnosticLogService service;

    @BeforeEach
    void setUp() {
        repository = mock(DiagnosticLogRepository.class);
        users = mock(AppUserService.class);
        service = new DiagnosticLogService(
                repository,
                users,
                new GovernanceProperties(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void recordCapturesScopeTraceAndRedactsSecrets() {
        service.error(
                "gateway",
                "UPSTREAM_TIMEOUT",
                "failed with Bearer abc.def and sk-1234567890abcdef",
                new IllegalStateException("boom"),
                scopeId,
                traceId,
                "/v1/chat/completions");

        ArgumentCaptor<Row> captor = ArgumentCaptor.forClass(Row.class);
        verify(repository).insert(captor.capture());
        Row row = captor.getValue();

        assertEquals("ERROR", row.level());
        assertEquals(scopeId, row.scopeId());
        assertEquals(traceId, row.traceId());
        assertEquals("/v1/chat/completions", row.requestPath());
        assertEquals(NOW, row.createdAt());
        assertFalse(row.message().contains("abc.def"));
        assertFalse(row.message().contains("sk-1234567890abcdef"));
        assertTrue(row.message().contains("[REDACTED"));
        assertTrue(row.detail().contains("IllegalStateException"));
    }

    @Test
    void recordFallsBackWhenMessageIsBlank() {
        service.warn("mail", null, "   ", null, null, null, null);

        ArgumentCaptor<Row> captor = ArgumentCaptor.forClass(Row.class);
        verify(repository).insert(captor.capture());
        assertEquals("No message was recorded.", captor.getValue().message());
        assertEquals("mail", captor.getValue().source());
    }

    @Test
    void recordNeverThrowsWhenTheWriteFails() {
        doThrow(new RuntimeException("database unavailable")).when(repository).insert(any());

        assertDoesNotThrow(() -> service.warn(
                "mail",
                "MAIL_DELIVERY_FAILED",
                "delivery failed",
                new RuntimeException("smtp"),
                scopeId,
                null,
                null));
    }

    @Test
    void logsReturnsANextCursorAndCountsOnTheFirstPage() {
        when(users.requireScopeId()).thenReturn(scopeId);
        Row first = row(1);
        Row second = row(2);
        Row third = row(3);
        when(repository.page(eq(scopeId), eq(DiagnosticLevel.WARN), isNull(), isNull(), eq(3)))
                .thenReturn(List.of(first, second, third));
        when(repository.counts(scopeId)).thenReturn(new Counts(3, 0));

        var page = service.logs(null, "warn", null, 2);

        assertEquals(2, page.items().size());
        assertNotNull(page.nextCursor());
        assertEquals(3, page.counts().warn());
        assertEquals(0, page.counts().error());
        assertEquals(
                new DiagnosticCursor(second.createdAt(), second.id()),
                DiagnosticCursor.decode(page.nextCursor()));
    }

    @Test
    void laterPagesDoNotRepeatCounts() {
        when(users.requireScopeId()).thenReturn(scopeId);
        DiagnosticCursor cursor = new DiagnosticCursor(NOW.minusSeconds(60), UUID.randomUUID());
        when(repository.page(
                eq(scopeId),
                eq(DiagnosticLevel.ERROR),
                eq(cursor.createdAt()),
                eq(cursor.id()),
                eq(51)))
                .thenReturn(List.of(row(4)));

        var page = service.logs(
                null,
                "ERROR",
                DiagnosticCursor.encode(cursor.createdAt(), cursor.id()),
                50);

        assertEquals(1, page.items().size());
        assertEquals(null, page.nextCursor());
        assertEquals(null, page.counts());
    }

    private Row row(int index) {
        return new Row(
                UUID.randomUUID(),
                scopeId,
                DiagnosticLevel.WARN.name(),
                "api",
                "CODE_" + index,
                "message " + index,
                null,
                null,
                "/api/v1/test",
                NOW.minusSeconds(index));
    }
}
