package local.governance.security;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import local.governance.api.APIException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/**
 * Application-side identity projection for local accounts.
 *
 * <p>Authentication is native: the application owns passwords, TOTP, recovery
 * codes and sessions. This service maps the authenticated local principal to
 * the application profile, private scope and gateway entitlement.
 */
@Service
public class AppUserService {

    public record AppUser(
            UUID id,
            String email,
            String displayName,
            String status,
            String gatewayEntitlement,
            UUID scopeId,
            Instant createdAt,
            Instant updatedAt,
            Instant disabledAt,
            long version) {}

    public record NativeUserPrincipal(
            UUID id,
            String email,
            UUID scopeId,
            String csrfToken,
            Instant recentAuthExpiresAt) {}

    private static final String SELECT = """
            SELECT u.id,
                   u.email,
                   u.display_name,
                   u.status,
                   u.gateway_entitlement,
                   s.id AS scope_id,
                   u.created_at,
                   u.updated_at,
                   u.disabled_at,
                   u.version
            FROM app_user u
            LEFT JOIN app_scope s ON s.owner_user_id = u.id
            """;

    private final JdbcClient jdbc;
    private final Clock clock;

    public AppUserService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public AppUser requireCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !(authentication.getPrincipal() instanceof NativeUserPrincipal nativePrincipal)) {
            throw APIException.signInRequired();
        }
        AppUser user = findById(nativePrincipal.id()).orElseThrow(APIException::signInRequired);
        if (!"ACTIVE".equals(user.status())) {
            throw new APIException("ACCOUNT_DISABLED", "This account is disabled.");
        }
        return user;
    }

    public UUID requireScopeId() {
        AppUser user = requireCurrentUser();
        if (user.scopeId() == null) {
            throw APIException.notFound();
        }
        return user.scopeId();
    }

    /**
     * Best-effort scope for diagnostics. Returns {@code null} instead of
     * throwing when the caller is anonymous or identity resolution fails, so
     * error reporting cannot itself break a request.
     */
    public UUID currentScopeIdOrNull() {
        try {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null
                    && authentication.getPrincipal() instanceof NativeUserPrincipal nativePrincipal) {
                return nativePrincipal.scopeId();
            }
        } catch (RuntimeException ignored) {
            // Diagnostics must not fail because identity lookup failed.
        }
        return null;
    }

    public void requireRecentAuth() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !(authentication.getPrincipal() instanceof NativeUserPrincipal nativePrincipal)) {
            throw APIException.signInRequired();
        }
        if (nativePrincipal.recentAuthExpiresAt() == null
                || nativePrincipal.recentAuthExpiresAt().isBefore(clock.instant())) {
            throw new APIException("RECENT_AUTH_REQUIRED", "Confirm your identity to continue.");
        }
    }

    public Optional<AppUser> findById(UUID id) {
        return jdbc.sql(SELECT + " WHERE u.id = :id")
                .param("id", id)
                .query(AppUserService::map)
                .optional();
    }

    public AppUser requireActive(UUID id) {
        AppUser user = findById(id).orElseThrow(APIException::signInRequired);
        if (!"ACTIVE".equals(user.status())) {
            throw new APIException("ACCOUNT_DISABLED", "This account is disabled.");
        }
        return user;
    }

    public AppUser requireGatewayEntitled(UUID id) {
        AppUser user = requireActive(id);
        if (user.scopeId() == null) {
            throw new APIException("GATEWAY_NOT_ENTITLED", "This account has no private scope.");
        }
        if (!"GRANTED".equals(user.gatewayEntitlement())) {
            throw new APIException(
                    "GATEWAY_NOT_ENTITLED",
                    "This account is not permitted to use the model gateway.");
        }
        return user;
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static AppUser map(ResultSet rs, int rowNum) throws SQLException {
        return new AppUser(
                rs.getObject("id", UUID.class),
                rs.getString("email"),
                rs.getString("display_name"),
                rs.getString("status"),
                rs.getString("gateway_entitlement"),
                rs.getObject("scope_id", UUID.class),
                instant(rs.getObject("created_at", OffsetDateTime.class)),
                instant(rs.getObject("updated_at", OffsetDateTime.class)),
                instant(rs.getObject("disabled_at", OffsetDateTime.class)),
                rs.getLong("version"));
    }
}
