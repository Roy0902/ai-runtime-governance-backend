package local.governance.authorization;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Human roles and the permissions they bundle. Roles are assigned by the
 * identity provider; permissions are the unit checked by the application.
 */
public enum Role {
    USER("user", Set.of(
            Permission.ACCOUNT_READ,
            Permission.ACCOUNT_SECURITY,
            Permission.CREDENTIAL_MANAGE,
            Permission.GROUP_READ,
            Permission.GROUP_MANAGE,
            Permission.TRACE_READ,
            Permission.DIAGNOSTIC_READ,
            Permission.USAGE_READ,
            Permission.PROMPT_APPROVE)),
    GATEWAY_USER("gateway-user", Set.of(Permission.GATEWAY_INVOKE)),
    // Reserved for a future application-local role store. Native/local auth
    // currently assigns only USER, plus GATEWAY_USER from the entitlement.
    OPERATOR("operator", Set.of(
            Permission.USER_READ,
            Permission.USER_MANAGE)),
    AUDITOR("auditor", Set.of(Permission.AUDIT_READ));
    private final String wireName;
    private final Set<Permission> permissions;

    Role(String wireName, Set<Permission> permissions) {
        this.wireName = wireName;
        this.permissions = permissions;
    }

    public String wireName() {
        return wireName;
    }

    public Set<Permission> permissions() {
        return permissions;
    }

    public static Optional<Role> fromWireName(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        for (Role role : values()) {
            if (role.wireName.equalsIgnoreCase(value.trim())) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }

    public static Set<Permission> permissionsOf(Set<Role> roles) {
        Set<Permission> result = new LinkedHashSet<>();
        for (Role role : roles) {
            result.addAll(role.permissions);
        }
        return result;
    }
}
