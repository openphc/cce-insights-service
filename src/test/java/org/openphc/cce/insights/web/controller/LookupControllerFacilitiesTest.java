package org.openphc.cce.insights.web.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.domain.repository.InboundEventRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.ProtocolDefinitionRepository;
import org.openphc.cce.insights.domain.repository.ProtocolInstanceRepository;
import org.openphc.cce.insights.service.PractitionerRankingService;
import tools.jackson.databind.json.JsonMapper;

/**
 * The global Facility and County filters' lists: facilities named as the facility ranking names
 * them, with their county, and the counties of the facility table. The repositories are mocked.
 */
class LookupControllerFacilitiesTest {

    private final MatcherEventLogRepository matcherEventLogRepository = mock(MatcherEventLogRepository.class);
    private final LookupController controller = new LookupController(
            mock(ProtocolDefinitionRepository.class), mock(ProtocolInstanceRepository.class),
            matcherEventLogRepository, mock(InboundEventRepository.class),
            mock(PractitionerRankingService.class), JsonMapper.builder().build());

    @Test
    void facilitiesAreNamedFromTheFacilityTableThenTheirEventsThenTheirIdListedByNameWithTheirCounty() {
        when(matcherEventLogRepository.findDistinctFacilityIds()).thenReturn(List.of("FAC-1", "FAC-2", "FAC-3"));
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.<Object[]>of(
                new Object[]{"FAC-1", "FAC-1"}, new Object[]{"FAC-2", "Kanja Health Centre"}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FAC-1", "Embu County Referral Hospital", "Embu County"}));

        List<Map<String, String>> facilities = controller.getFacilities().getBody().getData();

        assertThat(facilities).containsExactly(
                Map.of("id", "FAC-1", "name", "Embu County Referral Hospital", "county", "Embu County"),
                Map.of("id", "FAC-3", "name", "FAC-3"),
                Map.of("id", "FAC-2", "name", "Kanja Health Centre"));
    }

    @Test
    void countiesAreTheFacilityTablesDistrictsTrimmedOnceEachAToZ() {
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FAC-1", "Embu Referral", "Garissa County "},
                new Object[]{"FAC-2", "Kanja", "Embu County"},
                new Object[]{"FAC-3", "Iftin", "Garissa County"},
                new Object[]{"FAC-4", "No county", ""},
                new Object[]{"FAC-5", "No county either", null}));

        assertThat(controller.getCounties().getBody().getData()).containsExactly("Embu County", "Garissa County");
    }
}
