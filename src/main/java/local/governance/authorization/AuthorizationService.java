package local.governance.authorization;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import local.governance.api.APIException;
import local.governance.config.GovernanceProperties;
import local.governance.diagnostic.DiagnosticLogService;
import local.governance.security.AppUserService;
import local.governance.security.AppUserService.AppUser;
import local.governance.security.AppUserService.NativeUserPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Maps the authenticated account to roles and permissions, and enforces
 * capability checks.
 *
 * <p>This service does not decide which rows are visible. Every resource read
 * and write must still apply the caller's authenticated scope.
 */
@Service
public class AuthorizationService {

    public record Access(List<String> roles, List<String> permissions) {
        public static Access empty() {
            return new Access(List.of(), List.of());
        }
    }

    private final AppUserService users;
    private final DiagnosticLogService diagnostics;
    private final GovernanceProperties properties;

    public AuthorizationService(
            AppUserService users,
            DiagnosticLogService diagnostics,
            GovernanceProperties properties) {
        this.users = users;
        this.diagnostics = diagnostics;
        this.properties = properties;
    }

    /**
     * Roles and permissions for the web app context. Anonymous, disabled, and
     * setup-only sessions receive an empty access summary.
     */
    public Access currentAccess() {
        Optional<AppUser> user = currentUser();
        return user.map(this::accessFor).orElseGet(Access::empty);
    }

    public Access accessFor(AppUser user) {
        Set<Role> roles = rolesFor(user);
        Set<Permission> permissions = Role.permissionsOf(roles);
        return new Access(
                roles.stream().map(Role::wireName).toList(),
                permissions.stream().map(Permission::wireName).toList());
    }

    public List<String> currentRoles() {
        return currentAccess().roles();
    }

    public List<String> currentPermissions() {
        return currentAccess().permissions();
    }

    public boolean has(Permission permission) {
        Optional<AppUser> user = currentUser();
        return user.isPresent()
                && Role.permissionsOf(rolesFor(user.get())).contains(permission);
    }

    /**
     * Requires a capability. Authentication failures always surface as 401;
     * missing capabilities surface as 403 in enforce mode and as a diagnostic
     * warning in shadow mode.
     */
    public void require(Permission permission) {
        AuthorizationMode mode = mode();
        if (mode == AuthorizationMode.OFF) {
            return;
        }
        AppUser user = users.requireCurrentUser();
        if (Role.permissionsOf(rolesFor(user)).contains(permission)) {
            return;
        }
        if (mode == AuthorizationMode.SHADOW) {
            diagnostics.warn(
                    "authorization",
                    "PERMISSION_MISSING",
                    "Missing permission " + permission.wireName() + " for " + user.email(),
                    null,
                    user.scopeId(),
                    null,
                    requestPath());
            return;
        }
        throw new APIException("FORBIDDEN", "You do not have permission to use this feature.");
    }

    private Set<Role> rolesFor(AppUser user) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        // Every active account can use its own scope. This avoids locking a
        // user out if a provider role is temporarily missing; it does not
        // grant cross-scope access, which is enforced by scope_id.
        roles.add(Role.USER);
        // Native accounts only have the default user role; operator and
        // auditor are Keycloak realm roles. Avoid a second app_user lookup.
        if (!isNativePrincipal()) {
            for (String raw : users.currentRoles()) {
                // Gateway use is entitlement-derived in app_user. Ignore a directly
                // assigned gateway-user realm role so the two sources cannot diverge.
                Role.fromWireName(raw)
                        .filter((role) -> role != Role.GATEWAY_USER)
                        .ifPresent(roles::add);
            }
        }
        if ("GRANTED".equals(user.gatewayEntitlement())) {
            roles.add(Role.GATEWAY_USER);
        }
        return roles;
    }

    private static boolean isNativePrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null
                && authentication.getPrincipal() instanceof NativeUserPrincipal;
    }

    private AuthorizationMode mode() {
        return AuthorizationMode.parse(properties.getAuthz().getMode());
    }

    private Optional<AppUser> currentUser() {
        try {
            return Optional.of(users.requireCurrentUser());
        } catch (APIException exception) {
            return Optional.empty();
        }
    }

    private static String requestPath() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            return servlet.getRequest().getRequestURI();
        }
        return null;
    }
}
