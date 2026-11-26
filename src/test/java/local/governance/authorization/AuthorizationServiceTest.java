package local.governance.authorization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import local.governance.api.APIException;
import local.governance.config.GovernanceProperties;
import local.governance.diagnostic.DiagnosticLogService;
import local.governance.security.AppUserService;
import local.governance.security.AppUserService.AppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuthorizationServiceTest {

    private static final UUID SCOPE = UUID.randomUUID();

    private AppUserService users;
    private DiagnosticLogService diagnostics;
    private GovernanceProperties properties;
    private AuthorizationService service;

    @BeforeEach
    void setUp() {
        users = mock(AppUserService.class);
        diagnostics = mock(DiagnosticLogService.class);
        properties = new GovernanceProperties();
        service = new AuthorizationService(users, diagnostics, properties);
    }

    @Test
    void activeAccountGetsOwnScopePermissions() {
        when(users.requireCurrentUser()).thenReturn(user("ABSENT"));
        when(users.currentRoles()).thenReturn(List.of("user"));

        AuthorizationService.Access access = service.currentAccess();

        assertTrue(access.roles().contains("user"));
        assertFalse(access.roles().contains("gateway-user"));
        assertTrue(access.permissions().contains(Permission.TRACE_READ.wireName()));
        assertTrue(access.permissions().contains(Permission.DIAGNOSTIC_READ.wireName()));
        assertFalse(access.permissions().contains(Permission.GATEWAY_INVOKE.wireName()));
        assertFalse(access.permissions().contains(Permission.USER_MANAGE.wireName()));
    }

    @Test
    void grantedEntitlementAddsGatewayPermission() {
        when(users.requireCurrentUser()).thenReturn(user("GRANTED"));
        when(users.currentRoles()).thenReturn(List.of("user"));

        AuthorizationService.Access access = service.currentAccess();

        assertTrue(access.roles().contains("gateway-user"));
        assertTrue(access.permissions().contains(Permission.GATEWAY_INVOKE.wireName()));
    }

    @Test
    void operatorAddsUserManagementWithoutRoleManagement() {
        when(users.requireCurrentUser()).thenReturn(user("ABSENT"));
        when(users.currentRoles()).thenReturn(List.of("user", "operator"));

        AuthorizationService.Access access = service.currentAccess();

        assertTrue(access.permissions().contains(Permission.USER_READ.wireName()));
        assertTrue(access.permissions().contains(Permission.USER_MANAGE.wireName()));
        assertFalse(access.permissions().contains(Permission.ROLE_MANAGE.wireName()));
    }

    @Test
    void auditorAddsAuditReadOnly() {
        when(users.requireCurrentUser()).thenReturn(user("ABSENT"));
        when(users.currentRoles()).thenReturn(List.of("user", "auditor"));

        AuthorizationService.Access access = service.currentAccess();

        assertTrue(access.permissions().contains(Permission.AUDIT_READ.wireName()));
        assertFalse(access.permissions().contains(Permission.USER_MANAGE.wireName()));
    }

    @Test
    void directGatewayRoleDoesNotBypassEntitlement() {
        when(users.requireCurrentUser()).thenReturn(user("ABSENT"));
        when(users.currentRoles()).thenReturn(List.of("user", "gateway-user"));

        AuthorizationService.Access access = service.currentAccess();

        assertFalse(access.roles().contains("gateway-user"));
        assertFalse(access.permissions().contains(Permission.GATEWAY_INVOKE.wireName()));
    }

    @Test
    void unknownProviderRolesAreIgnored() {
        when(users.requireCurrentUser()).thenReturn(user("ABSENT"));
        when(users.currentRoles()).thenReturn(List.of("user", "realm-admin", "offline_access"));

        AuthorizationService.Access access = service.currentAccess();

        assertEquals(List.of("user"), access.roles());
    }

    @Test
    void enforceModeDeniesMissingPermission() {
        when(users.requireCurrentUser()).thenReturn(user("ABSENT"));
        when(users.currentRoles()).thenReturn(List.of("user"));

        APIException exception = assertThrows(
                APIException.class,
                () -> service.require(Permission.USER_MANAGE));

        assertEquals("FORBIDDEN", exception.code());
    }

    @Test
    void shadowModeAllowsAndRecordsTheMissingPermission() {
        properties.getAuthz().setMode("shadow");
        when(users.requireCurrentUser()).thenReturn(user("ABSENT"));
        when(users.currentRoles()).thenReturn(List.of("user"));

        service.require(Permission.USER_MANAGE);

        verify(diagnostics).warn(
                eq("authorization"),
                eq("PERMISSION_MISSING"),
                anyString(),
                isNull(),
                eq(SCOPE),
                isNull(),
                isNull());
    }

    @Test
    void offModeSkipsAuthorizationEntirely() {
        properties.getAuthz().setMode("off");

        service.require(Permission.USER_MANAGE);

        verify(users, never()).requireCurrentUser();
    }

    @Test
    void anonymousRequestIsRejectedAsUnauthenticated() {
        when(users.requireCurrentUser()).thenThrow(APIException.signInRequired());

        APIException exception = assertThrows(
                APIException.class,
                () -> service.require(Permission.TRACE_READ));

        assertEquals("SIGN_IN_REQUIRED", exception.code());
        assertEquals(AuthorizationService.Access.empty(), service.currentAccess());
    }

    private static AppUser user(String entitlement) {
        Instant now = Instant.parse("2026-11-26T10:00:00Z");
        return new AppUser(
                UUID.randomUUID(),
                "keycloak-sub",
                "person@example.test",
                "Person",
                "ACTIVE",
                entitlement,
                SCOPE,
                now,
                now,
                null,
                0);
    }
}
