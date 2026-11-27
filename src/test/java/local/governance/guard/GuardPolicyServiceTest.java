package local.governance.guard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import local.governance.api.APIException;
import local.governance.config.GovernanceProperties;
import local.governance.guard.GuardPolicyRepository.PolicyRow;
import local.governance.guard.GuardPolicyRepository.RevisionRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GuardPolicyServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-14T00:00:00Z");
    private static final UUID ACTOR = UUID.randomUUID();

    private GuardPolicyRepository repository;
    private GovernanceProperties properties;
    private GuardPolicyService service;
    private PolicyRow defaults;

    @BeforeEach
    void setUp() {
        repository = mock(GuardPolicyRepository.class);
        properties = new GovernanceProperties();
        properties.getGateway().setModels("gpt-4o,o4-mini");
        defaults = new PolicyRow(
                GuardPolicyRepository.DEFAULT_ID,
                GuardPolicyRepository.DEFAULT_KEY,
                GuardPolicyRepository.DEFAULT_NAME,
                1,
                true,
                NOW,
                NOW);
        when(repository.defaultPolicy()).thenReturn(Optional.of(defaults));
        when(repository.byKey(GuardPolicyRepository.DEFAULT_KEY)).thenReturn(Optional.of(defaults));
        when(repository.list()).thenReturn(List.of(defaults));
        when(repository.bindings()).thenReturn(List.of());
        when(repository.revision(GuardPolicyRepository.DEFAULT_ID, 1)).thenReturn(
                Optional.of(new RevisionRow(1, GuardPolicyRepository.BUILTIN_RULE_IDS, "[]")));
        service = new GuardPolicyService(
                repository,
                new GuardDetectorCatalog(new GuardDecisionCore()),
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new com.fasterxml.jackson.databind.ObjectMapper());
    }

    @Test
    void anUnboundModelResolvesToTheDefaultPolicy() {
        GuardPolicyService.Snapshot snapshot = service.resolve("gpt-4o");

        assertEquals(GuardPolicyRepository.DEFAULT_KEY, snapshot.key());
        assertEquals(1, snapshot.revision());
        assertEquals(
                GuardPolicyRepository.BUILTIN_RULE_IDS.size(),
                snapshot.enabledRuleIds().size());
    }

    @Test
    void aBoundModelResolvesToItsPolicyRevision() {
        PolicyRow custom = new PolicyRow(
                UUID.randomUUID(), "no-email", "No email", 3, false, NOW, NOW);
        when(repository.binding("o4-mini")).thenReturn(Optional.of(custom));
        when(repository.revision(custom.id(), 3)).thenReturn(
                Optional.of(new RevisionRow(3, List.of("FX-PHONE"), "[]")));

        GuardPolicyService.Snapshot snapshot = service.resolve("o4-mini");

        assertEquals("no-email", snapshot.key());
        assertEquals(3, snapshot.revision());
        assertEquals(java.util.Set.of("FX-PHONE"), snapshot.enabledRuleIds());
    }

    @Test
    void theOverviewShowsTheEffectivePolicyForEveryConfiguredModel() {
        GuardPolicyService.Overview overview = service.overview(true);

        assertTrue(overview.operator());
        assertEquals(2, overview.models().size());
        assertEquals("builtin", overview.models().get(0).policyKey());
        assertEquals(7, overview.rules().size());
    }

    @Test
    void unknownOrDuplicateRulesAreRejected() {
        APIException unknown = assertThrows(
                APIException.class,
                () -> service.create(ACTOR, "custom", "Custom", List.of("FX-UNKNOWN"), List.of()));
        assertEquals("REQUEST_INVALID", unknown.code());

        APIException duplicate = assertThrows(
                APIException.class,
                () -> service.create(ACTOR, "custom", "Custom", List.of("FX-EMAIL", "FX-EMAIL"), List.of()));
        assertEquals("REQUEST_INVALID", duplicate.code());
    }

    @Test
    void anInvalidKeyOrNameIsRejected() {
        APIException key = assertThrows(
                APIException.class,
                () -> service.create(ACTOR, "Not A Key", "Custom", List.of("FX-EMAIL"), List.of()));
        assertEquals("REQUEST_INVALID", key.code());

        APIException name = assertThrows(
                APIException.class,
                () -> service.create(ACTOR, "custom", "", List.of("FX-EMAIL"), List.of()));
        assertEquals("REQUEST_INVALID", name.code());
    }

    @Test
    void aDuplicateKeyIsRejected() {
        when(repository.byKey("custom")).thenReturn(Optional.of(defaults));

        APIException error = assertThrows(
                APIException.class,
                () -> service.create(ACTOR, "custom", "Custom", List.of("FX-EMAIL"), List.of()));

        assertEquals("POLICY_KEY_EXISTS", error.code());
    }

    @Test
    void aStaleRevisionIsRejected() {
        when(repository.appendRevision(
                        any(), anyInt(), anyString(), anyList(), anyString(), any(), any()))
                .thenReturn(false);

        APIException error = assertThrows(
                APIException.class,
                () -> service.update(ACTOR, "builtin", 1, null, List.of("FX-EMAIL"), List.of()));

        assertEquals("POLICY_REVISION_CONFLICT", error.code());
    }

    @Test
    void theDefaultPolicyCannotBeDeleted() {
        APIException error = assertThrows(APIException.class, () -> service.delete("builtin"));

        assertEquals("POLICY_PROTECTED", error.code());
    }

    @Test
    void anUnconfiguredModelCannotBeBound() {
        APIException error = assertThrows(
                APIException.class,
                () -> service.bind("not-a-model", "builtin"));

        assertEquals("MODEL_NOT_CONFIGURED", error.code());
    }
}
