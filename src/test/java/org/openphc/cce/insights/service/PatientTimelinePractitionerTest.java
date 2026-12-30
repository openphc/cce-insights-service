package org.openphc.cce.insights.service;

import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.domain.entity.MatcherEventLog;
import org.openphc.cce.insights.domain.entity.ProtocolDefinition;
import org.openphc.cce.insights.domain.entity.ProtocolInstance;
import org.openphc.cce.insights.domain.entity.StepInstance;
import org.openphc.cce.insights.domain.enums.ProtocolInstanceStatus;
import org.openphc.cce.insights.domain.enums.StepStatus;
import org.openphc.cce.insights.domain.repository.DeviationRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.ProtocolDefinitionRepository;
import org.openphc.cce.insights.domain.repository.ProtocolInstanceRepository;
import org.openphc.cce.insights.domain.repository.StepGroupInstanceRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.openphc.cce.insights.web.dto.PatientTimelineDto;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The practitioner the patient's Protocol Journey shows on a completed step. */
class PatientTimelinePractitionerTest {

    private static final String PATIENT_ID = "KE-SHRP-1";
    private static final UUID PROTOCOL_INSTANCE_ID = UUID.randomUUID();
    private static final UUID PROTOCOL_DEFINITION_ID = UUID.randomUUID();
    private static final OffsetDateTime DONE_AT = OffsetDateTime.parse("2026-12-16T09:00:00Z");

    private static final String PROTOCOL = """
            { "action": [
              { "id": "triage", "title": "Triage" },
              { "id": "diagnosis", "title": "Clinical Diagnosis" },
              { "id": "vitals", "title": "Vitals" }
            ] }
            """;

    private final List<StepInstance> stepInstances = new ArrayList<>();
    private final List<MatcherEventLog> events = new ArrayList<>();
    private MatcherEventLogRepository matcherEventLogRepository;
    private PatientTimelineService service;

    @BeforeEach
    void setUp() {
        ProtocolInstanceRepository protocolInstanceRepository = mock(ProtocolInstanceRepository.class);
        StepInstanceRepository stepInstanceRepository = mock(StepInstanceRepository.class);
        StepGroupInstanceRepository stepGroupInstanceRepository = mock(StepGroupInstanceRepository.class);
        ProtocolDefinitionRepository protocolDefinitionRepository = mock(ProtocolDefinitionRepository.class);
        DeviationRepository deviationRepository = mock(DeviationRepository.class);
        matcherEventLogRepository = mock(MatcherEventLogRepository.class);
        service = new PatientTimelineService(protocolInstanceRepository, stepInstanceRepository,
                stepGroupInstanceRepository, protocolDefinitionRepository, deviationRepository,
                matcherEventLogRepository, JsonMapper.builder().build());

        when(protocolInstanceRepository.findByPatientId(PATIENT_ID)).thenReturn(List.of(ProtocolInstance.builder()
                .id(PROTOCOL_INSTANCE_ID)
                .protocolDefinitionId(PROTOCOL_DEFINITION_ID)
                .patientId(PATIENT_ID)
                .protocolCanonical("http://openphc.org/fhir/PlanDefinition/kenya|1.0")
                .status(ProtocolInstanceStatus.ACTIVE)
                .enrolledAt(DONE_AT)
                .build()));
        when(protocolDefinitionRepository.findById(PROTOCOL_DEFINITION_ID)).thenReturn(Optional.of(
                ProtocolDefinition.builder().id(PROTOCOL_DEFINITION_ID).definition(PROTOCOL).build()));
        when(stepInstanceRepository.findByProtocolInstanceIdIn(any())).thenReturn(stepInstances);
        when(stepGroupInstanceRepository.findByProtocolInstanceIdIn(any())).thenReturn(List.of());
        when(deviationRepository.findByProtocolInstanceIdIn(any())).thenReturn(List.of());
        when(matcherEventLogRepository.findByMatcherEventIds(any())).thenReturn(events);
    }

    @Test
    void aPractitionerWithoutADisplayOnTheStepEvent_isNamedFromAnotherOfTheirEvents() {
        step("diagnosis", """
                {"resourceType":"Condition","asserter":{"reference":"Practitioner/KE-SHRPR-8FEF"}}""");
        when(matcherEventLogRepository.findPractitionerEventBodies(any())).thenReturn(List.of("""
                {"resourceType":"Encounter","participant":[{"individual":
                  {"reference":"Practitioner/KE-SHRPR-8FEF","display":"Rosewinnie Adhiambo"}}]}"""));

        assertThat(journeyRow("diagnosis").getPractitioner()).isEqualTo("Rosewinnie Adhiambo");
    }

    @Test
    void aPractitionerWithNoDisplayAnywhere_showsTheirIdWithoutThePrefix() {
        step("triage", """
                {"resourceType":"Encounter","participant":[{"individual":{"reference":"Practitioner/KE-SHRPR-0AFF"}}]}""");
        when(matcherEventLogRepository.findPractitionerEventBodies(any())).thenReturn(List.of());

        assertThat(journeyRow("triage").getPractitioner()).isEqualTo("KE-SHRPR-0AFF");
    }

    @Test
    void aDisplayOnTheStepEvent_isShown_andOnlyUnnamedPractitionersAreLookedUp() {
        step("vitals", """
                {"resourceType":"Observation","performer":[{"reference":"Practitioner/P-9","display":"Eli Mutwiri"}]}""");
        step("triage", """
                {"resourceType":"Encounter","participant":[{"individual":{"reference":"Practitioner/P-2"}}]}""");
        List<Collection<String>> lookedUp = new ArrayList<>();
        when(matcherEventLogRepository.findPractitionerEventBodies(any())).thenAnswer(inv -> {
            lookedUp.add(List.copyOf(inv.<Collection<String>>getArgument(0)));
            return List.of();
        });

        assertThat(journeyRow("vitals").getPractitioner()).isEqualTo("Eli Mutwiri");
        assertThat(lookedUp).allSatisfy(refs -> assertThat(refs).containsExactly("Practitioner/P-2"));
    }

    @Test
    void aConsentPerformedByThePatient_namesNoPractitioner() {
        // The patient consenting is the Consent's performer: not a practitioner, as on the Practitioner page.
        step("vitals", """
                {"resourceType":"Consent","performer":[{"reference":"Patient/KE-SHRP-C70EFB37","display":"Amina Hassan"}]}""");

        assertThat(journeyRow("vitals").getPractitioner()).isNull();
    }

    @Test
    void onlyAPractitionerReferenceNamesAPractitioner_notADisplayOrAnotherKindOfReference() {
        step("triage", """
                {"resourceType":"Encounter","participant":[{"individual":{"display":"Front desk"}},
                  {"individual":{"reference":"RelatedPerson/R-1","display":"Mother"}}]}""");
        step("diagnosis", """
                {"resourceType":"Condition","asserter":{"reference":"Patient/KE-SHRP-1"}}""");

        assertThat(journeyRow("triage").getPractitioner()).isNull();
        assertThat(journeyRow("diagnosis").getPractitioner()).isNull();
    }

    @Test
    void whenEveryPractitionerIsNamed_noLookupRuns() {
        step("vitals", """
                {"resourceType":"Observation","performer":[{"reference":"Practitioner/P-9","display":"Eli Mutwiri"}]}""");

        assertThat(journeyRow("vitals").getPractitioner()).isEqualTo("Eli Mutwiri");
        verify(matcherEventLogRepository, never()).findPractitionerEventBodies(any());
    }

    private void step(String actionId, String eventBody) {
        UUID eventId = UUID.randomUUID();
        events.add(MatcherEventLog.builder().id(eventId).data(eventBody).build());
        stepInstances.add(StepInstance.builder()
                .id(UUID.randomUUID())
                .protocolInstanceId(PROTOCOL_INSTANCE_ID)
                .actionId(actionId)
                .stepStatus(StepStatus.COMPLETED)
                .completedAt(DONE_AT)
                .matchedEventId(eventId)
                .build());
    }

    private PatientTimelineDto.JourneyStep journeyRow(String actionId) {
        return service.getTimeline(PATIENT_ID).getProtocols().get(0).getJourney().stream()
                .filter(row -> row.getActionId().equals(actionId))
                .findFirst()
                .orElseThrow();
    }
}
