package org.openphc.cce.insights.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.domain.repository.DeviationRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.ProtocolInstanceRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.openphc.cce.insights.web.dto.PractitionerRankingDto;
import tools.jackson.databind.json.JsonMapper;

/** A practitioner's facility is named as the facility ranking names it. The repositories are mocked. */
class PractitionerRankingServiceTest {

    private final MatcherEventLogRepository matcherEventLogRepository = mock(MatcherEventLogRepository.class);
    private final StepInstanceRepository stepInstanceRepository = mock(StepInstanceRepository.class);
    private final PractitionerRankingService service = new PractitionerRankingService(matcherEventLogRepository,
            stepInstanceRepository, mock(DeviationRepository.class),
            mock(ProtocolInstanceRepository.class), JsonMapper.builder().build());

    @Test
    void theFacilityIsNamedFromTheFacilityTableThenItsEventsThenItsId_andNoFacilityStaysEmpty() {
        when(matcherEventLogRepository.findPractitionerCandidateEvents(any(), any(), any())).thenReturn(List.of(
                candidate("P-1", "FAC-1", "Practitioner/a"),
                candidate("P-2", "FAC-2", "Practitioner/b"),
                candidate("P-3", "FAC-3", "Practitioner/c"),
                candidate("P-4", null, "Practitioner/d")));
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.<Object[]>of(
                new Object[]{"FAC-1", "FAC-1"}, new Object[]{"FAC-2", "Kanja Health Centre"}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FAC-1", "Embu County Referral Hospital", "Embu County"}));

        List<PractitionerRankingDto> rankings = service.getRankings("complianceRate", "desc", 50, null, null, null, null);

        assertThat(rankings)
                .extracting(PractitionerRankingDto::getPractitionerRef, PractitionerRankingDto::getFacilityName)
                .containsExactlyInAnyOrder(
                        tuple("Practitioner/a", "Embu County Referral Hospital"),
                        tuple("Practitioner/b", "Kanja Health Centre"),
                        tuple("Practitioner/c", "FAC-3"),
                        tuple("Practitioner/d", null));
    }

    @Test
    void aPractitionerWithNoStepsHasNoScoreAndFollowsTheScoredOnesUnranked() {
        when(matcherEventLogRepository.findPractitionerCandidateEvents(any(), any(), any())).thenReturn(List.of(
                candidate("P-NO-STEPS", "FAC-1", "Practitioner/no-steps"),
                candidate("P-LOW", "FAC-1", "Practitioner/low"),
                candidate("P-HIGH", "FAC-1", "Practitioner/high")));
        when(stepInstanceRepository.findStepComplianceByPatientIds(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"P-LOW", 10L, 2L},
                new Object[]{"P-HIGH", 10L, 9L}));

        List<PractitionerRankingDto> rankings = service.getRankings("complianceRate", "asc", 50, null, null, null, null);

        // Worst first: no steps must not read as 0% and head the list
        assertThat(rankings)
                .extracting(PractitionerRankingDto::getPractitionerRef, PractitionerRankingDto::getRank,
                        PractitionerRankingDto::getComplianceRate)
                .containsExactly(
                        tuple("Practitioner/low", 1, 20.0),
                        tuple("Practitioner/high", 2, 90.0),
                        tuple("Practitioner/no-steps", 0, null));
    }

    @Test
    void byNameSameNamesSitTogetherAndEachKeepsItsComplianceRank() {
        when(matcherEventLogRepository.findPractitionerCandidateEvents(any(), any(), any())).thenReturn(List.of(
                named("P-1", "Practitioner/omar-2", "OMAR ISMAIL"),
                named("P-2", "Practitioner/zed", "Zed Kamau"),
                named("P-3", "Practitioner/omar-1", "Omar Ismail"),
                named("P-4", "Practitioner/amina", "Amina Ali")));
        // Zed best, then omar-2, then omar-1; Amina has no steps, so no rank
        when(stepInstanceRepository.findStepComplianceByPatientIds(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"P-1", 10L, 6L},
                new Object[]{"P-2", 10L, 9L},
                new Object[]{"P-3", 10L, 3L}));

        List<PractitionerRankingDto> aToZ = service.getRankings(
                PractitionerRankingService.PRACTITIONER_NAME, "asc", 50, null, null, null, null);

        assertThat(aToZ)
                .extracting(PractitionerRankingDto::getPractitionerRef, PractitionerRankingDto::getRank)
                .containsExactly(
                        tuple("Practitioner/amina", 0),
                        tuple("Practitioner/omar-1", 3),
                        tuple("Practitioner/omar-2", 2),
                        tuple("Practitioner/zed", 1));
        // The limit applies after the name order
        assertThat(service.getRankings(PractitionerRankingService.PRACTITIONER_NAME, "desc", 1, null, null, null, null))
                .extracting(PractitionerRankingDto::getPractitionerRef).containsExactly("Practitioner/zed");
    }

    private static Object[] named(String patientId, String practitionerRef, String display) {
        return new Object[]{patientId, "FAC-1", "{\"resourceType\":\"Encounter\",\"participant\":[{\"individual\":"
                + "{\"reference\":\"" + practitionerRef + "\",\"display\":\"" + display + "\"}}]}"};
    }

    private static Object[] candidate(String patientId, String facilityId, String practitionerRef) {
        return new Object[]{patientId, facilityId, "{\"resourceType\":\"Encounter\",\"participant\":[{\"individual\":"
                + "{\"reference\":\"" + practitionerRef + "\"}}]}"};
    }
}
