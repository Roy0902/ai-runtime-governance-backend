package local.governance.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ApiResponseTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void serializesTheUppercaseEnvelope() throws Exception {
        String json = objectMapper.writeValueAsString(ApiResponse.ok(Map.of("state", "ANONYMOUS")));
        JsonNode node = objectMapper.readTree(json);

        assertEquals("OK", node.path("CODE").asText());
        assertEquals("OK", node.path("MESSAGE").asText());
        assertEquals("ANONYMOUS", node.path("DATA").path("state").asText());
        assertTrue(node.has("CODE"));
        assertTrue(node.has("MESSAGE"));
        assertTrue(node.has("DATA"));
    }

    @Test
    void serializesAuthenticationErrorsWithDiagnosticData() throws Exception {
        UUID correlationId = UUID.randomUUID();
        String json = objectMapper.writeValueAsString(ApiResponse.error(
                "SIGN_IN_FAILED",
                "Sign-in failed.",
                new ApiErrorData(correlationId, null, null)));
        JsonNode node = objectMapper.readTree(json);

        assertEquals("SIGN_IN_FAILED", node.path("CODE").asText());
        assertEquals("Sign-in failed.", node.path("MESSAGE").asText());
        assertEquals(correlationId.toString(), node.path("DATA").path("correlationId").asText());
    }
}
