package local.governance.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import local.governance.api.ApiResponse;
import local.governance.authentication.api.response.AuthenticationContextResponse;
import local.governance.authentication.application.AuthenticationService;
import local.governance.authorization.AuthorizationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Session context for the local authentication flow. The web app calls this
 * endpoint for account state, roles and permissions.
 */
@RestController
@RequestMapping("/api/v1/session")
public class SessionContextController {

    private final AuthenticationService nativeAuthentication;
    private final AuthorizationService authorization;

    public SessionContextController(
            AuthenticationService nativeAuthentication,
            AuthorizationService authorization) {
        this.nativeAuthentication = nativeAuthentication;
        this.authorization = authorization;
    }

    @GetMapping("/context")
    public ApiResponse<Map<String, Object>> context(
            HttpServletRequest request,
            HttpServletResponse response) {
        AuthenticationContextResponse nativeContext = nativeAuthentication.context(request, response);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("state", nativeContext.state());
        body.put("csrfToken", nativeContext.csrfToken());
        body.put("setupExpiresAt", nativeContext.setupExpiresAt());
        body.put("enrollmentPurpose", nativeContext.enrollmentPurpose());
        body.put("account", nativeContext.account());
        AuthorizationService.Access access = authorization.currentAccess();
        body.put("roles", access.roles());
        body.put("permissions", access.permissions());
        return ApiResponse.ok(body);
    }
}
