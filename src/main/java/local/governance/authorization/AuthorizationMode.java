package local.governance.authorization;

import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public enum AuthorizationMode {
    OFF,
    SHADOW,
    ENFORCE;

    private static final Logger log = LoggerFactory.getLogger(AuthorizationMode.class);

    public static AuthorizationMode parse(String value) {
        if (value == null || value.isBlank()) {
            return ENFORCE;
        }
        try {
            return AuthorizationMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            log.warn("Unknown governance.authz.mode '{}'; enforcing authorization", value);
            return ENFORCE;
        }
    }
}
