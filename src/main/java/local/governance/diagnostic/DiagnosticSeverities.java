package local.governance.diagnostic;

import java.util.Set;

/**
 * Chooses whether a handled failure is a warning or an error for the private
 * diagnostic console. Client errors (4xx) are not captured.
 */
public final class DiagnosticSeverities {

    private static final Set<String> WARN_CODES = Set.of(
            "UPSTREAM_UNAVAILABLE",
            "UPSTREAM_TIMEOUT",
            "TEMPORARILY_UNAVAILABLE",
            "LANGFUSE_UNAVAILABLE",
            "GATEWAY_DISABLED",
            "GUARD_EVALUATION_FAILED");

    private DiagnosticSeverities() {
    }

    public static DiagnosticLevel forHttpStatus(int status, String code) {
        if (status < 500) {
            return null;
        }
        return code != null && WARN_CODES.contains(code)
                ? DiagnosticLevel.WARN
                : DiagnosticLevel.ERROR;
    }
}
