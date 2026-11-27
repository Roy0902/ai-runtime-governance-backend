package local.governance.diagnostic;

import local.governance.api.APIException;

/**
 * Severity of a captured diagnostic entry. Only warnings and errors are
 * persisted; ordinary informational logging stays in the application log.
 */
public enum DiagnosticLevel {
    WARN,
    ERROR;

    public static DiagnosticLevel parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return DiagnosticLevel.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new APIException("REQUEST_INVALID", "Choose warnings, errors, or both.");
        }
    }
}
