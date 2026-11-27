package local.governance.guard.api;

import java.util.List;
import local.governance.api.APIException;
import local.governance.guard.GuardPolicyService;
import local.governance.guard.GuardPolicyService.ModelView;
import local.governance.guard.GuardPolicyService.Overview;
import local.governance.guard.GuardPolicyService.PolicyView;
import local.governance.guard.GuardPolicyService.Preview;
import local.governance.guard.GuardSkill;
import local.governance.guard.GuardrailOperatorAuthority;
import local.governance.security.AppUserService;
import local.governance.security.AppUserService.AppUser;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/guardrails")
public class GuardrailController {

    private final AppUserService users;
    private final GuardrailOperatorAuthority authority;
    private final GuardPolicyService policies;
    private final local.governance.guard.GuardSkillEvaluator skillEvaluator;

    public GuardrailController(
            AppUserService users,
            GuardrailOperatorAuthority authority,
            GuardPolicyService policies,
            local.governance.guard.GuardSkillEvaluator skillEvaluator) {
        this.users = users;
        this.authority = authority;
        this.policies = policies;
        this.skillEvaluator = skillEvaluator;
    }

    @GetMapping
    public Overview overview() {
        AppUser user = users.requireCurrentUser();
        return policies.overview(authority.isOperator(user));
    }

    @PostMapping("/policies")
    @ResponseStatus(HttpStatus.CREATED)
    public PolicyView create(@RequestBody(required = false) CreatePolicyRequest body) {
        AppUser operator = authority.requireOperator();
        users.requireRecentAuth();
        CreatePolicyRequest request = body == null ? new CreatePolicyRequest(null, null, null, null) : body;
        return policies.create(
                operator.id(), request.key(), request.name(), request.enabledRuleIds(), request.skills());
    }

    @PutMapping("/policies/{key}")
    public PolicyView update(
            @PathVariable String key,
            @RequestBody(required = false) UpdatePolicyRequest body) {
        AppUser operator = authority.requireOperator();
        users.requireRecentAuth();
        UpdatePolicyRequest request = body == null
                ? new UpdatePolicyRequest(null, null, null, null)
                : body;
        return policies.update(
                operator.id(),
                key,
                request.expectedRevision(),
                request.name(),
                request.enabledRuleIds(),
                request.skills());
    }

    @DeleteMapping("/policies/{key}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String key) {
        authority.requireOperator();
        users.requireRecentAuth();
        policies.delete(key);
    }

    @PutMapping("/models/{model}")
    public ModelView bind(@PathVariable String model, @RequestBody(required = false) BindRequest body) {
        authority.requireOperator();
        users.requireRecentAuth();
        BindRequest request = body == null ? new BindRequest(null) : body;
        return policies.bind(model, request.policyKey());
    }

    @DeleteMapping("/models/{model}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unbind(@PathVariable String model) {
        authority.requireOperator();
        users.requireRecentAuth();
        policies.unbind(model);
    }

    @PostMapping("/preview")
    public Preview preview(@RequestBody(required = false) PreviewRequest body) {
        users.requireCurrentUser();
        PreviewRequest request = body == null
                ? new PreviewRequest(null, null, null)
                : body;
        return policies.preview(request.policyKey(), request.message(), request.enabledRuleIds());
    }

    @PostMapping("/skills/test")
    public SkillTestResponse testSkill(@RequestBody(required = false) TestSkillRequest body) {
        authority.requireOperator();
        TestSkillRequest request = body == null ? new TestSkillRequest(null, null) : body;
        GuardSkill skill = policies.validateSkill(request.skill());
        String input = request.input() == null ? "" : request.input();
        if (input.length() > 65_536) {
            throw APIException.invalid("input", "Use at most 65,536 characters.");
        }
        try {
            local.governance.guard.GuardSkillEvaluator.Verdict verdict = skillEvaluator.test(skill, input);
            return new SkillTestResponse(verdict.outcome().name(), verdict.reason());
        } catch (local.governance.guard.GuardSkillEvaluator.SkillFailure failure) {
            throw new APIException("SKILL_TEST_FAILED", "The skill did not return a usable verdict.");
        }
    }

    public record CreatePolicyRequest(
            String key, String name, List<String> enabledRuleIds, List<GuardSkill> skills) {}

    public record UpdatePolicyRequest(
            Integer expectedRevision,
            String name,
            List<String> enabledRuleIds,
            List<GuardSkill> skills) {}

    public record BindRequest(String policyKey) {}

    public record PreviewRequest(String policyKey, String message, List<String> enabledRuleIds) {}

    public record TestSkillRequest(GuardSkill skill, String input) {}

    public record SkillTestResponse(String decision, String reason) {}
}
