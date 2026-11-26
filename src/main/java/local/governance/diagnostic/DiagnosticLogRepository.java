package local.governance.diagnostic;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DiagnosticLogRepository {

    public record Row(
            UUID id,
            UUID scopeId,
            String level,
            String source,
            String code,
            String message,
            String detail,
            UUID traceId,
            String requestPath,
            Instant createdAt) {}

    public record Counts(long warn, long error) {}

    private static final String SELECT = """
            SELECT id, scope_id, level, source, code, message, detail, trace_id,
                   request_path, created_at
            FROM diagnostic_log
            """;

    private final JdbcClient jdbc;

    public DiagnosticLogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(Row row) {
        jdbc.sql("""
                INSERT INTO diagnostic_log (
                    id, scope_id, level, source, code, message, detail, trace_id,
                    request_path, created_at)
                VALUES (
                    :id, :scope, :level, :source, :code, :message, :detail, :traceId,
                    :requestPath, :createdAt)
                """)
                .param("id", row.id())
                .param("scope", row.scopeId())
                .param("level", row.level())
                .param("source", row.source())
                .param("code", row.code())
                .param("message", row.message())
                .param("detail", row.detail())
                .param("traceId", row.traceId())
                .param("requestPath", row.requestPath())
                .param("createdAt", timestamp(row.createdAt()))
                .update();
    }

    /**
     * Newest-first page for one private scope. The optional cursor is the last
     * row already shown, so repeated load-more calls stay stable while new
     * warnings and errors are written.
     */
    public List<Row> page(
            UUID scopeId,
            DiagnosticLevel level,
            Instant beforeCreatedAt,
            UUID beforeId,
            int limit) {
        StringBuilder sql = new StringBuilder(SELECT);
        sql.append(" WHERE scope_id = :scope");
        if (level != null) {
            sql.append(" AND level = :level");
        }
        if (beforeCreatedAt != null && beforeId != null) {
            sql.append(" AND (created_at, id) < (:beforeAt, :beforeId)");
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit");

        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString())
                .param("scope", scopeId)
                .param("limit", limit);
        if (level != null) {
            statement = statement.param("level", level.name());
        }
        if (beforeCreatedAt != null && beforeId != null) {
            statement = statement
                    .param("beforeAt", timestamp(beforeCreatedAt))
                    .param("beforeId", beforeId);
        }
        return statement.query(DiagnosticLogRepository::map).list();
    }

    public Counts counts(UUID scopeId) {
        long warn = 0;
        long error = 0;
        for (var entry : jdbc.sql("""
                SELECT level, count(*) AS total
                FROM diagnostic_log
                WHERE scope_id = :scope
                GROUP BY level
                """)
                .param("scope", scopeId)
                .query((rs, rowNum) -> java.util.Map.entry(rs.getString("level"), rs.getLong("total")))
                .list()) {
            if ("WARN".equals(entry.getKey())) {
                warn = entry.getValue();
            } else if ("ERROR".equals(entry.getKey())) {
                error = entry.getValue();
            }
        }
        return new Counts(warn, error);
    }

    public int deleteOlderThan(Instant cutoff) {
        return jdbc.sql("DELETE FROM diagnostic_log WHERE created_at < :cutoff")
                .param("cutoff", timestamp(cutoff))
                .update();
    }

    /**
     * Keeps the newest {@code maxEntries} rows per scope. Unattributed rows
     * form their own partition and are bounded the same way.
     */
    public int trimToMaximum(int maxEntries) {
        if (maxEntries <= 0) {
            return 0;
        }
        return jdbc.sql("""
                DELETE FROM diagnostic_log
                WHERE id IN (
                    SELECT id FROM (
                        SELECT id,
                               row_number() OVER (
                                   PARTITION BY scope_id
                                   ORDER BY created_at DESC, id DESC) AS position
                        FROM diagnostic_log
                    ) ranked
                    WHERE ranked.position > :max
                )
                """)
                .param("max", maxEntries)
                .update();
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static Row map(ResultSet rs, int rowNum) throws SQLException {
        return new Row(
                rs.getObject("id", UUID.class),
                rs.getObject("scope_id", UUID.class),
                rs.getString("level"),
                rs.getString("source"),
                rs.getString("code"),
                rs.getString("message"),
                rs.getString("detail"),
                rs.getObject("trace_id", UUID.class),
                rs.getString("request_path"),
                instant(rs.getObject("created_at", OffsetDateTime.class)));
    }
}
