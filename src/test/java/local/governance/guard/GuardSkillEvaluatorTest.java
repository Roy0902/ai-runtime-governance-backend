package local.governance.guard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import local.governance.config.GovernanceProperties;
import local.governance.gateway.GatewayUpstreamClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GuardSkillEvaluatorTest {

    private GatewayUpstreamClient upstream;
    private GuardSkillEvaluator evaluator;

    @BeforeEach
    void setUp() {
        upstream = mock(GatewayUpstreamClient.class);
        GovernanceProperties properties = new GovernanceProperties();
        properties.getGuardrails().setSkillTimeoutSeconds(2);
        evaluator = new GuardSkillEvaluator(upstream, new ObjectMapper(), properties);
    }

    @Test
    void aDenyVerdictBlocksThePrompt() {
        response(200, "{\"choices\":[{\"message\":{\"content\":\"{\\\"decision\\\":\\\"deny\\\",\\\"reason\\\":\\\"blocked\\\"}\"}}]}");

        List<GuardSkillEvaluator.Verdict> verdicts = evaluator.evaluate(
                List.of(skill("judge", GuardOutcome.DENY)), "message");

        assertEquals(1, verdicts.size());
        assertEquals(GuardOutcome.DENY, verdicts.get(0).outcome());
        assertEquals("judge", verdicts.get(0).skillKey());
    }

    @Test
    void anAllowVerdictIsNotReported() {
        response(200, "{\"choices\":[{\"message\":{\"content\":\"{\\\"decision\\\":\\\"allow\\\"}\"}}]}");

        assertEquals(List.of(), evaluator.evaluate(
                List.of(skill("judge", GuardOutcome.DENY)), "message"));
    }

    @Test
    void invalidContentFailsClosed() {
        response(200, "{\"choices\":[{\"message\":{\"content\":\"not a verdict\"}}]}");

        assertThrows(GuardSkillEvaluator.SkillFailure.class, () -> evaluator.evaluate(
                List.of(skill("judge", GuardOutcome.DENY)), "message"));
    }

    @Test
    void anUnusableStatusFailsClosed() {
        response(500, "{}");

        assertThrows(GuardSkillEvaluator.SkillFailure.class, () -> evaluator.evaluate(
                List.of(skill("judge", GuardOutcome.DENY)), "message"));
    }

    @Test
    void aDisabledSkillIsNotEvaluated() {
        GuardSkill disabled = new GuardSkill(
                "judge", "Judge", "instructions", "gpt-4o", GuardOutcome.DENY, 100, false);

        assertEquals(List.of(), evaluator.evaluate(List.of(disabled), "message"));
    }

    private void response(int status, String body) {
        @SuppressWarnings("unchecked")
        HttpResponse<java.io.InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(
                new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        when(upstream.sendChatCompletion(any(), anyBoolean(), anyString())).thenReturn(response);
    }

    private static GuardSkill skill(String key, GuardOutcome outcome) {
        return new GuardSkill(key, "Judge", "TEST_VERDICT", "gpt-4o", outcome, 100, true);
    }
}
