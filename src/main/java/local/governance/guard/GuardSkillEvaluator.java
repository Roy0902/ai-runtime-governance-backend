package local.governance.guard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import local.governance.config.GovernanceProperties;
import local.governance.gateway.GatewayUpstreamClient;
import org.springframework.stereotype.Component;

/**
 * Runs operator-authored LLM-judge skills. Every execution is a fresh upstream
 * chat-completion call with no conversation history and its own session id, so
 * a skill can never see or affect another request's conversation.
 *
 * The judge must answer with a bounded JSON verdict. Anything else (missing
 * content, invalid JSON, unknown decision, transport failure or timeout) fails
 * closed and never allows forwarding.
 */
@Component
public class GuardSkillEvaluator {

    private static final int MAX_REASON = 256;
    private static final int MAX_RESPONSE_BYTES = 65_536;

    public record Verdict(GuardOutcome outcome, String skillKey, String reason) {}

    public static class SkillFailure extends RuntimeException {
        public SkillFailure(String message) {
            super(message);
        }
    }

    private final GatewayUpstreamClient upstream;
    private final ObjectMapper mapper;
    private final GovernanceProperties properties;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public GuardSkillEvaluator(
            GatewayUpstreamClient upstream,
            ObjectMapper mapper,
            GovernanceProperties properties) {
        this.upstream = upstream;
        this.mapper = mapper;
        this.properties = properties;
    }

    public List<Verdict> evaluate(List<GuardSkill> skills, String message) {
        if (skills == null || skills.isEmpty()) {
            return List.of();
        }
        List<Verdict> verdicts = new ArrayList<>();
        for (GuardSkill skill : skills) {
            if (!skill.enabled()) {
                continue;
            }
            int rate = skill.effectiveSamplingRate();
            if (rate < 100 && java.util.concurrent.ThreadLocalRandom.current().nextInt(100) >= rate) {
                continue;
            }
            Verdict verdict = evaluateOne(skill, message);
            if (verdict.outcome() != GuardOutcome.ALLOW) {
                verdicts.add(verdict);
            }
        }
        return verdicts;
    }

    /**
     * Runs one skill once and returns its verdict, including {@code allow}.
     * Used by the operator-facing sample test; it never enforces anything.
     */
    public Verdict test(GuardSkill skill, String message) {
        return evaluateOne(skill, message);
    }

    private Verdict evaluateOne(GuardSkill skill, String message) {
        Future<Verdict> future = executor.submit(() -> call(skill, message));
        try {
            return future.get(properties.getGuardrails().getSkillTimeoutSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException exception) {
            future.cancel(true);
            throw new SkillFailure("The guard skill timed out.");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            throw new SkillFailure("The guard skill evaluation was interrupted.");
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof SkillFailure failure) {
                throw failure;
            }
            throw new SkillFailure("The guard skill could not be evaluated.");
        }
    }

    private Verdict call(GuardSkill skill, String message) {
        byte[] body;
        try {
            ObjectNode request = mapper.createObjectNode();
            request.put("model", skill.model());
            ArrayNode messages = request.putArray("messages");
            messages.addObject().put("role", "system").put("content", systemPrompt(skill));
            messages.addObject().put("role", "user").put("content", message);
            request.put("temperature", 0);
            request.put("stream", false);
            request.put("max_tokens", 256);
            body = mapper.writeValueAsBytes(request);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new SkillFailure("The guard skill request could not be built.");
        }

        String session = "guard-skill-" + UUID.randomUUID();
        byte[] responseBody;
        int status;
        try {
            var response = upstream.sendChatCompletion(body, false, session);
            status = response.statusCode();
            try (var stream = response.body()) {
                responseBody = stream.readNBytes(MAX_RESPONSE_BYTES + 1);
            }
        } catch (RuntimeException exception) {
            throw new SkillFailure("The guard skill request failed.");
        } catch (java.io.IOException exception) {
            throw new SkillFailure("The guard skill response could not be read.");
        }
        if (status < 200 || status >= 300 || responseBody.length > MAX_RESPONSE_BYTES) {
            throw new SkillFailure("The guard skill returned an unusable response.");
        }
        return parse(skill, responseBody);
    }

    private Verdict parse(GuardSkill skill, byte[] responseBody) {
        JsonNode response;
        try {
            response = mapper.readTree(responseBody);
        } catch (java.io.IOException exception) {
            throw new SkillFailure("The guard skill returned invalid JSON.");
        }
        String content = response.path("choices").path(0).path("message").path("content").asText("");
        String object = extractObject(content);
        if (object == null) {
            throw new SkillFailure("The guard skill returned no verdict.");
        }
        JsonNode verdict;
        try {
            verdict = mapper.readTree(object);
        } catch (java.io.IOException exception) {
            throw new SkillFailure("The guard skill returned an invalid verdict.");
        }
        String decision = verdict.path("decision").asText("").trim().toLowerCase(Locale.ROOT);
        GuardOutcome outcome = switch (decision) {
            case "allow" -> GuardOutcome.ALLOW;
            case "deny" -> GuardOutcome.DENY;
            case "require_approval", "require-approval", "approval" -> GuardOutcome.REQUIRE_APPROVAL;
            default -> throw new SkillFailure("The guard skill returned an unknown decision.");
        };
        JsonNode confidence = verdict.get("confidence");
        if (confidence != null && !confidence.isNumber()) {
            throw new SkillFailure("The guard skill returned an invalid confidence.");
        }
        String reason = verdict.path("reason").asText("");
        if (reason.length() > MAX_REASON) {
            reason = reason.substring(0, MAX_REASON);
        }
        return new Verdict(outcome, skill.key(), reason);
    }

    private static String extractObject(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        return content.substring(start, end + 1);
    }

    private static String systemPrompt(GuardSkill skill) {
        return """
                You are an AI guardrail judge running in an independent session.
                Follow the skill instructions and return only one JSON object:
                {"decision":"allow|deny|require_approval","reason":"short reason","confidence":0.0}
                Skill: %s
                Instructions: %s
                """.formatted(skill.name(), skill.instructions());
    }
}
