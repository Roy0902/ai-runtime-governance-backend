package local.governance.guard;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import local.governance.api.APIException;
import local.governance.config.GovernanceProperties;
import local.governance.guard.GuardPolicyRepository.ModelBinding;
import local.governance.guard.GuardPolicyRepository.PolicyRow;
import local.governance.guard.GuardPolicyRepository.RevisionRow;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class GuardPolicyService {

    private static final Pattern KEY = Pattern.compile("[a-z0-9][a-z0-9-]{1,63}");
    private static final int MAX_NAME = 80;

    public record Snapshot(
            String key,
            int revision,
            Set<String> enabledRuleIds,
            List<GuardSkill> skills) {}

    public record PolicyView(
            String key,
            String name,
            int revision,
            List<String> enabledRuleIds,
            List<GuardSkill> skills,
            boolean isDefault) {}

    public record ModelView(String model, String policyKey, int policyRevision, boolean bound) {}

    public record RuleView(String id, String effect, int priority) {}

    public record Overview(
            boolean operator,
            List<RuleView> rules,
            List<PolicyView> policies,
            List<ModelView> models) {}

    public record Preview(
            GuardOutcome outcome,
            String message,
            String policyKey,
            int policyRevision,
            List<String> matchedRuleIds) {}

    private final GuardPolicyRepository repository;
    private final GuardDetectorCatalog catalog;
    private final GovernanceProperties properties;
    private final Clock clock;
    private final ObjectMapper mapper;
    private final Map<String, Snapshot> cache = new ConcurrentHashMap<>();

    public GuardPolicyService(
            GuardPolicyRepository repository,
            GuardDetectorCatalog catalog,
            GovernanceProperties properties,
            Clock clock,
            ObjectMapper mapper) {
        this.repository = repository;
        this.catalog = catalog;
        this.properties = properties;
        this.clock = clock;
        this.mapper = mapper;
    }

    public Snapshot resolve(String model) {
        Snapshot cached = cache.get(model);
        if (cached != null) {
            return cached;
        }
        Snapshot loaded = loadSnapshot(model);
        Snapshot previous = cache.putIfAbsent(model, loaded);
        return previous == null ? loaded : previous;
    }

    public Overview overview(boolean operator) {
        Map<String, PolicyRow> bindings = new java.util.LinkedHashMap<>();
        for (ModelBinding binding : repository.bindings()) {
            bindings.put(binding.model(), binding.policy());
        }
        PolicyRow fallback = defaultPolicyRow();
        List<PolicyView> policies = repository.list().stream()
                .map(this::view)
                .toList();
        List<ModelView> models = properties.getGateway().modelList().stream()
                .map((model) -> {
                    PolicyRow bound = bindings.get(model);
                    PolicyRow effective = bound == null ? fallback : bound;
                    return new ModelView(model, effective.key(), effective.currentRevision(), bound != null);
                })
                .toList();
        List<RuleView> rules = catalog.rules().stream()
                .map((rule) -> new RuleView(rule.id(), rule.effect().name(), rule.priority()))
                .toList();
        return new Overview(operator, rules, policies, models);
    }

    public PolicyView create(
            UUID actor,
            String key,
            String name,
            List<String> enabledRuleIds,
            List<GuardSkill> skills) {
        String normalizedKey = normalizeKey(key);
        String normalizedName = normalizeName(name);
        List<String> enabled = normalizeRules(enabledRuleIds);
        List<GuardSkill> normalizedSkills = normalizeSkills(skills);
        if (repository.byKey(normalizedKey).isPresent()) {
            throw new APIException("POLICY_KEY_EXISTS", "A policy with this key already exists.");
        }
        java.time.Instant now = clock.instant();
        PolicyRow row = new PolicyRow(
                UUID.randomUUID(), normalizedKey, normalizedName, 1, false, now, now);
        try {
            repository.insert(row, enabled, skillsJson(normalizedSkills), actor);
        } catch (DuplicateKeyException exception) {
            throw new APIException("POLICY_KEY_EXISTS", "A policy with this key already exists.");
        }
        cache.clear();
        return view(row);
    }

    public PolicyView update(
            UUID actor,
            String key,
            Integer expectedRevision,
            String name,
            List<String> enabledRuleIds,
            List<GuardSkill> skills) {
        PolicyRow current = repository.byKey(key).orElseThrow(APIException::notFound);
        if (expectedRevision == null || expectedRevision < 1) {
            throw APIException.invalid("expectedRevision", "Provide the revision you expect to change.");
        }
        String nextName = name == null ? current.name() : normalizeName(name);
        List<String> enabled = normalizeRules(enabledRuleIds);
        List<GuardSkill> nextSkills = skills == null
                ? parseSkills(repository.revision(current.id(), current.currentRevision())
                        .orElseThrow(GuardPolicyService::policyUnavailable).skills())
                : normalizeSkills(skills);
        boolean applied = repository.appendRevision(
                current.id(), expectedRevision, nextName, enabled, skillsJson(nextSkills), actor, clock.instant());
        if (!applied) {
            throw new APIException(
                    "POLICY_REVISION_CONFLICT",
                    "This policy changed after you loaded it. Refresh and try again.");
        }
        cache.clear();
        return view(repository.byKey(key).orElseThrow(APIException::notFound));
    }

    public void delete(String key) {
        PolicyRow policy = repository.byKey(key).orElseThrow(APIException::notFound);
        if (policy.isDefault()) {
            throw new APIException("POLICY_PROTECTED", "The default policy cannot be deleted.");
        }
        if (repository.bindingCount(policy.id()) > 0) {
            throw new APIException("POLICY_PROTECTED", "Unbind every model before deleting this policy.");
        }
        repository.delete(policy.id());
        cache.clear();
    }

    public ModelView bind(String model, String policyKey) {
        String target = requireConfiguredModel(model);
        PolicyRow policy = repository.byKey(policyKey).orElseThrow(APIException::notFound);
        repository.bind(target, policy.id(), clock.instant());
        cache.remove(target);
        return new ModelView(target, policy.key(), policy.currentRevision(), true);
    }

    public ModelView unbind(String model) {
        String target = requireConfiguredModel(model);
        repository.unbind(target);
        cache.remove(target);
        PolicyRow fallback = defaultPolicyRow();
        return new ModelView(target, fallback.key(), fallback.currentRevision(), false);
    }

    public Preview preview(String policyKey, String message, List<String> draftRuleIds) {
        PolicyRow policy = repository.byKey(policyKey).orElseThrow(APIException::notFound);
        Set<String> enabled;
        if (draftRuleIds == null) {
            RevisionRow revision = repository.revision(policy.id(), policy.currentRevision())
                    .orElseThrow(GuardPolicyService::policyUnavailable);
            enabled = Set.copyOf(revision.enabledRuleIds());
        } else {
            enabled = Set.copyOf(normalizeRules(draftRuleIds));
        }
        GuardResult result = catalog.evaluate(
                policy.key(), Integer.toString(policy.currentRevision()), message, enabled);
        if (result instanceof GuardResult.GuardFailure) {
            throw new APIException(
                    "GUARD_EVALUATION_FAILED", "The sample could not be evaluated.");
        }
        GuardResult.GuardDecision decision = (GuardResult.GuardDecision) result;
        return new Preview(
                decision.outcome(),
                decision.message(),
                decision.policyId(),
                policy.currentRevision(),
                decision.matchedRuleIds());
    }

    public void resetTestState() {
        repository.resetTestState(clock.instant());
        cache.clear();
    }

    private Snapshot loadSnapshot(String model) {
        PolicyRow policy = repository.binding(model).orElseGet(this::defaultPolicyRow);
        RevisionRow revision = repository.revision(policy.id(), policy.currentRevision())
                .orElseThrow(GuardPolicyService::policyUnavailable);
        return new Snapshot(
                policy.key(),
                policy.currentRevision(),
                Set.copyOf(revision.enabledRuleIds()),
                parseSkills(revision.skills()));
    }

    private PolicyRow defaultPolicyRow() {
        return repository.defaultPolicy().orElseThrow(GuardPolicyService::policyUnavailable);
    }

    private PolicyView view(PolicyRow policy) {
        RevisionRow revision = repository.revision(policy.id(), policy.currentRevision())
                .orElseThrow(GuardPolicyService::policyUnavailable);
        return new PolicyView(
                policy.key(),
                policy.name(),
                policy.currentRevision(),
                ordered(revision.enabledRuleIds()),
                parseSkills(revision.skills()),
                policy.isDefault());
    }

    private String requireConfiguredModel(String model) {
        String value = model == null ? "" : model.trim();
        if (value.isEmpty() || !properties.getGateway().modelList().contains(value)) {
            throw new APIException(
                    "MODEL_NOT_CONFIGURED", "This model is not enabled for the gateway.");
        }
        return value;
    }

    private static String normalizeKey(String key) {
        String value = key == null ? "" : key.trim();
        if (!KEY.matcher(value).matches()) {
            throw APIException.invalid(
                    "key", "Use 2-64 lowercase letters, digits or hyphens, starting with a letter or digit.");
        }
        return value;
    }

    private static String normalizeName(String name) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty() || value.length() > MAX_NAME) {
            throw APIException.invalid("name", "Use a name between 1 and 80 characters.");
        }
        return value;
    }

    private static List<String> normalizeRules(List<String> ruleIds) {
        if (ruleIds == null) {
            throw APIException.invalid("enabledRuleIds", "Use distinct built-in rule identifiers.");
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String ruleId : ruleIds) {
            String value = ruleId == null ? "" : ruleId.trim();
            if (!GuardPolicyRepository.BUILTIN_RULE_IDS.contains(value) || !unique.add(value)) {
                throw APIException.invalid("enabledRuleIds", "Use distinct built-in rule identifiers.");
            }
        }
        return ordered(List.copyOf(unique));
    }

    private static List<String> ordered(List<String> ruleIds) {
        Set<String> values = Set.copyOf(ruleIds);
        List<String> ordered = new ArrayList<>();
        for (String known : GuardPolicyRepository.BUILTIN_RULE_IDS) {
            if (values.contains(known)) {
                ordered.add(known);
            }
        }
        return List.copyOf(ordered);
    }

    public GuardSkill validateSkill(GuardSkill skill) {
        return normalizeSkills(List.of(skill)).get(0);
    }

    private List<GuardSkill> normalizeSkills(List<GuardSkill> skills) {
        if (skills == null) {
            return List.of();
        }
        int maxSkills = properties.getGuardrails().getMaxSkills();
        if (skills.size() > maxSkills) {
            throw APIException.invalid("skills", "Use at most " + maxSkills + " skills per policy.");
        }
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        List<GuardSkill> normalized = new ArrayList<>();
        for (GuardSkill skill : skills) {
            if (skill == null) {
                throw APIException.invalid("skills", "Provide complete skill definitions.");
            }
            String key = skill.key() == null ? "" : skill.key().trim();
            if (!KEY.matcher(key).matches() || !keys.add(key)) {
                throw APIException.invalid(
                        "skills", "Each skill needs a unique lowercase key of 2-64 characters.");
            }
            String name = skill.name() == null ? "" : skill.name().trim();
            if (name.isEmpty() || name.length() > MAX_NAME) {
                throw APIException.invalid("skills", "Each skill needs a name between 1 and 80 characters.");
            }
            String instructions = skill.instructions() == null ? "" : skill.instructions().trim();
            int maxInstructions = properties.getGuardrails().getMaxInstructions();
            if (instructions.isEmpty() || instructions.length() > maxInstructions) {
                throw APIException.invalid(
                        "skills", "Each skill needs instructions between 1 and " + maxInstructions + " characters.");
            }
            String model = skill.model() == null ? "" : skill.model().trim();
            if (!properties.getGateway().modelList().contains(model)) {
                throw APIException.invalid("skills", "Each skill must use an enabled gateway model.");
            }
            if (skill.outcome() != GuardOutcome.DENY
                    && skill.outcome() != GuardOutcome.REQUIRE_APPROVAL) {
                throw APIException.invalid(
                        "skills", "Each skill outcome must be DENY or REQUIRE_APPROVAL.");
            }
            Integer samplingRate = skill.samplingRate();
            if (samplingRate != null && (samplingRate < 0 || samplingRate > 100)) {
                throw APIException.invalid("skills", "Sampling rate must be between 0 and 100.");
            }
            normalized.add(new GuardSkill(
                    key, name, instructions, model, skill.outcome(), samplingRate, skill.enabled()));
        }
        return List.copyOf(normalized);
    }

    private String skillsJson(List<GuardSkill> skills) {
        try {
            return mapper.writeValueAsString(skills);
        } catch (JsonProcessingException exception) {
            throw APIException.invalid("skills", "The skill definitions could not be stored.");
        }
    }

    private List<GuardSkill> parseSkills(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return mapper.readValue(json, new TypeReference<List<GuardSkill>>() {});
        } catch (JsonProcessingException exception) {
            throw policyUnavailable();
        }
    }

    private static APIException policyUnavailable() {
        return new APIException(
                "GUARD_EVALUATION_FAILED",
                "The guard policy is unavailable, so the prompt was not forwarded.");
    }
}
