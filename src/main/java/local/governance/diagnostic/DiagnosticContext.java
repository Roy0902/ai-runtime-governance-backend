package local.governance.diagnostic;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;

/**
 * Request-scoped carrier for the authorization scope of a runtime credential.
 *
 * <p>Gateway and hook credentials authenticate outside Spring Security, so the
 * error advice cannot read the scope from the security context. The controller
 * that authenticates the credential records the resolved scope on the request
 * instead, where the diagnostic advice can find it.
 */
public final class DiagnosticContext {

    public static final String SCOPE_ATTRIBUTE = "governance.diagnosticScopeId";

    private DiagnosticContext() {
    }

    public static void setScope(HttpServletRequest request, UUID scopeId) {
        if (request != null && scopeId != null) {
            request.setAttribute(SCOPE_ATTRIBUTE, scopeId);
        }
    }

    public static UUID scope(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object value = request.getAttribute(SCOPE_ATTRIBUTE);
        return value instanceof UUID scopeId ? scopeId : null;
    }
}
