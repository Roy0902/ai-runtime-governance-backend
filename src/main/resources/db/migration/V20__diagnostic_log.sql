-- Persisted warning/error console.
--
-- Diagnostic rows are scoped to the account that caused them so the web
-- console can show only the signed-in account's own warnings and errors. A
-- row may have no scope when the failure happened outside an authenticated
-- request (for example a background worker); those rows are retained for
-- operators but are not shown in a private account console.
CREATE TABLE diagnostic_log (
    id uuid PRIMARY KEY,
    scope_id uuid REFERENCES app_scope (id) ON DELETE CASCADE,
    level text NOT NULL CHECK (level IN ('WARN', 'ERROR')),
    source text NOT NULL,
    code text,
    message text NOT NULL,
    detail text,
    trace_id uuid,
    request_path text,
    created_at timestamptz NOT NULL
);

CREATE INDEX diagnostic_log_scope_created_idx
    ON diagnostic_log (scope_id, created_at DESC, id DESC);

CREATE INDEX diagnostic_log_scope_level_created_idx
    ON diagnostic_log (scope_id, level, created_at DESC, id DESC);

CREATE INDEX diagnostic_log_created_idx
    ON diagnostic_log (created_at DESC, id DESC);
