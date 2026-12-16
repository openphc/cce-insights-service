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
    private final PractitionerRankingService service = new PractitionerRankingService(matcherEventLogRepository,
            mock(StepInstanceRepository.class), mock(DeviationRepository.class),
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

    private static Object[] candidate(String patientId, String facilityId, String practitionerRef) {
        return new Object[]{patientId, facilityId, "{\"resourceType\":\"Encounter\",\"participant\":[{\"individual\":"
                + "{\"reference\":\"" + practitionerRef + "\"}}]}"};
    }
}
