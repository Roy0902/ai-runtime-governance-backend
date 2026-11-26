package local.governance.authorization;

/**
 * Stable resource:action permissions checked by the authorization layer.
 *
 * <p>Permissions gate capabilities. They never replace the per-account
 * {@code scope_id} predicate that decides which rows a caller may see.
 */
public enum Permission {
    ACCOUNT_READ("account:read"),
    ACCOUNT_SECURITY("account:security"),
    CREDENTIAL_MANAGE("credential:manage"),
    GROUP_READ("group:read"),
    GROUP_MANAGE("group:manage"),
    TRACE_READ("trace:read"),
    DIAGNOSTIC_READ("diagnostic:read"),
    USAGE_READ("usage:read"),
    PROMPT_APPROVE("prompt:approve"),
    GATEWAY_INVOKE("gateway:invoke"),
    USER_READ("user:read"),
    USER_MANAGE("user:manage"),
    ROLE_MANAGE("role:manage"),
    AUDIT_READ("audit:read");

    private final String wireName;

    Permission(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }
}
