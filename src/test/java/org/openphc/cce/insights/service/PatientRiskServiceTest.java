package org.openphc.cce.insights.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.domain.repository.DeviationRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.openphc.cce.insights.web.dto.AtRiskHotspotDto;

/** Hotspots name each facility, and give its county, as the facility ranking does. The repositories are mocked. */
class PatientRiskServiceTest {

    private final DeviationRepository deviationRepository = mock(DeviationRepository.class);
    private final StepInstanceRepository stepInstanceRepository = mock(StepInstanceRepository.class);
    private final MatcherEventLogRepository matcherEventLogRepository = mock(MatcherEventLogRepository.class);
    private final PatientRiskService service =
            new PatientRiskService(deviationRepository, stepInstanceRepository, matcherEventLogRepository);

    @BeforeEach
    void noNamesByDefault() {
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.of());
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.of());
    }

    @Test
    void aHotspotTakesItsNameFromTheFacilityTableFirst() {
        when(stepInstanceRepository.findAtRiskHotspotCounts(any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-14-114740-0", 7L, 0L, 0L}));
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-14-114740-0", "FID-14-114740-0"}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-14-114740-0", "Embu County Referral Hospital", "Embu County"}));

        List<AtRiskHotspotDto> hotspots = service.getAtRiskHotspots(null, null);

        assertThat(hotspots).singleElement()
                .extracting(AtRiskHotspotDto::getFacilityName)
                .isEqualTo("Embu County Referral Hospital");
    }

    @Test
    void aHotspotMissingFromTheFacilityTableFallsBackToItsEventNameThenItsId() {
        when(stepInstanceRepository.findAtRiskHotspotCounts(any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EVENT", 1L, 0L, 0L},
                new Object[]{"FID-UNKNOWN", 1L, 0L, 0L}));
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EVENT", "Kanja Health Centre"}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EVENT", " ", "Embu County"}));

        List<AtRiskHotspotDto> hotspots = service.getAtRiskHotspots(null, null);

        assertThat(hotspots).extracting(AtRiskHotspotDto::getFacilityName)
                .containsExactly("Kanja Health Centre", "FID-UNKNOWN");
    }

    @Test
    void aHotspotGivesItsCountyFromTheFacilityTableAndNoneWhenBlankOrUnregistered() {
        when(stepInstanceRepository.findAtRiskHotspotCounts(any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EMBU", 1L, 0L, 0L},
                new Object[]{"FID-BLANK", 1L, 0L, 0L},
                new Object[]{"FID-UNREGISTERED", 1L, 0L, 0L}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EMBU", "Embu County Referral Hospital", "Embu County"},
                new Object[]{"FID-BLANK", "Kanja Health Centre", " "}));

        List<AtRiskHotspotDto> hotspots = service.getAtRiskHotspots(null, null);

        assertThat(hotspots).extracting(AtRiskHotspotDto::getDistrictName)
                .containsExactly("Embu County", null, null);
    }
}
