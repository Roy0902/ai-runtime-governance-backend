package local.governance.guard;

import java.util.Locale;
import local.governance.api.APIException;
import local.governance.config.GovernanceProperties;
import local.governance.security.AppUserService;
import local.governance.security.AppUserService.AppUser;
import org.springframework.stereotype.Component;

@Component
public class GuardrailOperatorAuthority {

    private final AppUserService users;
    private final GovernanceProperties properties;

    public GuardrailOperatorAuthority(AppUserService users, GovernanceProperties properties) {
        this.users = users;
        this.properties = properties;
    }

    public boolean isOperator(AppUser user) {
        if (user == null || user.email() == null) {
            return false;
        }
        String email = user.email().trim().toLowerCase(Locale.ROOT);
        return properties.getGuardrails().operatorList().contains(email);
    }

    public AppUser requireOperator() {
        AppUser user = users.requireCurrentUser();
        if (!isOperator(user)) {
            throw new APIException(
                    "OPERATOR_REQUIRED", "Guardrail policies are managed by deployment operators.");
        }
        return user;
    }
}
