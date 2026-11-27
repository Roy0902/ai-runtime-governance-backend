package local.governance.guard;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class GuardPolicyRepository {

    public static final String DEFAULT_KEY = "builtin";
    public static final String DEFAULT_NAME = "Built-in defaults";
    public static final UUID DEFAULT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final List<String> BUILTIN_RULE_IDS = List.of(
            "FX-EMAIL",
            "FX-PHONE",
            "FX-CREDENTIAL",
            "FX-API-TOKEN",
            "FX-CARD",
            "FX-FINANCIAL",
            "FX-INJECTION");

    public record PolicyRow(
            UUID id,
            String key,
            String name,
            int currentRevision,
            boolean isDefault,
            Instant createdAt,
            Instant updatedAt) {}

    public record RevisionRow(int revision, List<String> enabledRuleIds, String skills) {}

    private final JdbcClient jdbc;

    public GuardPolicyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<PolicyRow> list() {
        return jdbc.sql("""
                SELECT * FROM guard_policy
                ORDER BY is_default DESC, policy_key ASC
                """)
                .query(GuardPolicyRepository::map)
                .list();
    }

    public Optional<PolicyRow> byKey(String key) {
        return jdbc.sql("SELECT * FROM guard_policy WHERE policy_key = :key")
                .param("key", key)
                .query(GuardPolicyRepository::map)
                .optional();
    }

    public Optional<PolicyRow> defaultPolicy() {
        return jdbc.sql("SELECT * FROM guard_policy WHERE is_default")
                .query(GuardPolicyRepository::map)
                .optional();
    }

    public Optional<RevisionRow> revision(UUID policyId, int revision) {
        return jdbc.sql("""
                SELECT revision, enabled_rule_ids, skills
                FROM guard_policy_revision
                WHERE policy_id = :policy AND revision = :revision
                """)
                .param("policy", policyId)
                .param("revision", revision)
                .query(GuardPolicyRepository::mapRevision)
                .optional();
    }

    public Optional<PolicyRow> binding(String model) {
        return jdbc.sql("""
                SELECT p.* FROM guard_policy_model m
                JOIN guard_policy p ON p.id = m.policy_id
                WHERE m.model = :model
                """)
                .param("model", model)
                .query(GuardPolicyRepository::map)
                .optional();
    }

    public List<ModelBinding> bindings() {
        return jdbc.sql("""
                SELECT m.model, p.* FROM guard_policy_model m
                JOIN guard_policy p ON p.id = m.policy_id
                """)
                .query((rs, rowNum) -> new ModelBinding(rs.getString("model"), map(rs, rowNum)))
                .list();
    }

    @Transactional
    public void insert(PolicyRow policy, List<String> enabledRuleIds, String skills, UUID changedBy) {
        jdbc.sql("""
                INSERT INTO guard_policy (
                    id, policy_key, name, current_revision, is_default, created_at, updated_at)
                VALUES (:id, :key, :name, 1, FALSE, :createdAt, :updatedAt)
                """)
                .param("id", policy.id())
                .param("key", policy.key())
                .param("name", policy.name())
                .param("createdAt", ts(policy.createdAt()))
                .param("updatedAt", ts(policy.updatedAt()))
                .update();
        jdbc.sql("""
                INSERT INTO guard_policy_revision (
                    policy_id, revision, enabled_rule_ids, skills, changed_by, created_at)
                VALUES (:policy, 1, :rules, :skills, :changedBy, :createdAt)
                """)
                .param("policy", policy.id())
                .param("rules", encode(enabledRuleIds))
                .param("skills", skills == null ? "[]" : skills)
                .param("changedBy", changedBy)
                .param("createdAt", ts(policy.createdAt()))
                .update();
    }

    @Transactional
    public boolean appendRevision(
            UUID policyId,
            int expectedRevision,
            String name,
            List<String> enabledRuleIds,
            String skills,
            UUID changedBy,
            Instant now) {
        int next = expectedRevision + 1;
        int updated = jdbc.sql("""
                UPDATE guard_policy
                SET current_revision = :next, name = :name, updated_at = :now
                WHERE id = :id AND current_revision = :expected
                """)
                .param("next", next)
                .param("name", name)
                .param("now", ts(now))
                .param("id", policyId)
                .param("expected", expectedRevision)
                .update();
        if (updated == 0) {
            return false;
        }
        jdbc.sql("""
                INSERT INTO guard_policy_revision (
                    policy_id, revision, enabled_rule_ids, skills, changed_by, created_at)
                VALUES (:policy, :revision, :rules, :skills, :changedBy, :now)
                """)
                .param("policy", policyId)
                .param("revision", next)
                .param("rules", encode(enabledRuleIds))
                .param("skills", skills == null ? "[]" : skills)
                .param("changedBy", changedBy)
                .param("now", ts(now))
                .update();
        return true;
    }

    public void delete(UUID policyId) {
        jdbc.sql("DELETE FROM guard_policy WHERE id = :id")
                .param("id", policyId)
                .update();
    }

    public long bindingCount(UUID policyId) {
        return jdbc.sql("SELECT COUNT(*) FROM guard_policy_model WHERE policy_id = :policy")
                .param("policy", policyId)
                .query(Long.class)
                .single();
    }

    public void bind(String model, UUID policyId, Instant now) {
        jdbc.sql("""
                INSERT INTO guard_policy_model (model, policy_id, updated_at)
                VALUES (:model, :policy, :now)
                ON CONFLICT (model) DO UPDATE
                SET policy_id = EXCLUDED.policy_id, updated_at = EXCLUDED.updated_at
                """)
                .param("model", model)
                .param("policy", policyId)
                .param("now", ts(now))
                .update();
    }

    public void unbind(String model) {
        jdbc.sql("DELETE FROM guard_policy_model WHERE model = :model")
                .param("model", model)
                .update();
    }

    public void resetTestState(Instant now) {
        jdbc.sql("DELETE FROM guard_policy_model").update();
        jdbc.sql("DELETE FROM guard_policy WHERE NOT is_default").update();
        jdbc.sql("""
                INSERT INTO guard_policy (
                    id, policy_key, name, current_revision, is_default, created_at, updated_at)
                VALUES (:id, :key, :name, 1, TRUE, :now, :now)
                ON CONFLICT (id) DO UPDATE
                SET name = EXCLUDED.name, current_revision = 1, updated_at = EXCLUDED.updated_at
                """)
                .param("id", DEFAULT_ID)
                .param("key", DEFAULT_KEY)
                .param("name", DEFAULT_NAME)
                .param("now", ts(now))
                .update();
        jdbc.sql("DELETE FROM guard_policy_revision WHERE policy_id = :id AND revision <> 1")
                .param("id", DEFAULT_ID)
                .update();
        jdbc.sql("""
                INSERT INTO guard_policy_revision (
                    policy_id, revision, enabled_rule_ids, skills, changed_by, created_at)
                VALUES (:id, 1, :rules, '[]', NULL, :now)
                ON CONFLICT (policy_id, revision) DO UPDATE
                SET enabled_rule_ids = EXCLUDED.enabled_rule_ids, skills = EXCLUDED.skills
                """)
                .param("id", DEFAULT_ID)
                .param("rules", encode(BUILTIN_RULE_IDS))
                .param("now", ts(now))
                .update();
    }

    public record ModelBinding(String model, PolicyRow policy) {}

    private static String encode(List<String> ruleIds) {
        return String.join(",", ruleIds);
    }

    private static List<String> decode(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter((entry) -> !entry.isEmpty())
                .toList();
    }

    private static OffsetDateTime ts(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static PolicyRow map(ResultSet rs, int rowNum) throws SQLException {
        return new PolicyRow(
                rs.getObject("id", UUID.class),
                rs.getString("policy_key"),
                rs.getString("name"),
                rs.getInt("current_revision"),
                rs.getBoolean("is_default"),
                instant(rs.getObject("created_at", OffsetDateTime.class)),
                instant(rs.getObject("updated_at", OffsetDateTime.class)));
    }

    private static RevisionRow mapRevision(ResultSet rs, int rowNum) throws SQLException {
        return new RevisionRow(
                rs.getInt("revision"),
                decode(rs.getString("enabled_rule_ids")),
                rs.getString("skills"));
    }
}
