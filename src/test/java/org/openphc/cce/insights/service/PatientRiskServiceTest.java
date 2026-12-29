package org.openphc.cce.insights.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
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
        when(stepInstanceRepository.findAtRiskHotspotCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-14-114740-0", 7L, 0L, 0L}));
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-14-114740-0", "FID-14-114740-0"}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-14-114740-0", "Embu County Referral Hospital", "Embu County"}));

        List<AtRiskHotspotDto> hotspots = service.getAtRiskHotspots(null, null, null);

        assertThat(hotspots).singleElement()
                .extracting(AtRiskHotspotDto::getFacilityName)
                .isEqualTo("Embu County Referral Hospital");
    }

    @Test
    void aHotspotMissingFromTheFacilityTableFallsBackToItsEventNameThenItsId() {
        when(stepInstanceRepository.findAtRiskHotspotCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EVENT", 1L, 0L, 0L},
                new Object[]{"FID-UNKNOWN", 1L, 0L, 0L}));
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EVENT", "Kanja Health Centre"}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EVENT", " ", "Embu County"}));

        List<AtRiskHotspotDto> hotspots = service.getAtRiskHotspots(null, null, null);

        assertThat(hotspots).extracting(AtRiskHotspotDto::getFacilityName)
                .containsExactly("Kanja Health Centre", "FID-UNKNOWN");
    }

    @Test
    void aHotspotGivesItsCountyFromTheFacilityTableAndNoneWhenBlankOrUnregistered() {
        when(stepInstanceRepository.findAtRiskHotspotCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EMBU", 1L, 0L, 0L},
                new Object[]{"FID-BLANK", 1L, 0L, 0L},
                new Object[]{"FID-UNREGISTERED", 1L, 0L, 0L}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EMBU", "Embu County Referral Hospital", "Embu County"},
                new Object[]{"FID-BLANK", "Kanja Health Centre", " "}));

        List<AtRiskHotspotDto> hotspots = service.getAtRiskHotspots(null, null, null);

        assertThat(hotspots).extracting(AtRiskHotspotDto::getFacilityId, AtRiskHotspotDto::getDistrictName)
                .containsExactlyInAnyOrder(
                        tuple("FID-EMBU", "Embu County"), tuple("FID-BLANK", null), tuple("FID-UNREGISTERED", null));
    }

    @Test
    void hotspotsComeWorstFirstThenLowestComplianceThenById() {
        // rows: [facility, non-compliant, at risk, on track]
        when(stepInstanceRepository.findAtRiskHotspotCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-FEW", 1L, 0L, 9L},
                new Object[]{"FID-MOST", 3L, 4L, 1L},
                new Object[]{"FID-TIE-B", 2L, 0L, 2L},
                new Object[]{"FID-TIE-A", 2L, 0L, 2L},
                new Object[]{"FID-TIE-WORSE", 0L, 2L, 0L}));

        List<AtRiskHotspotDto> hotspots = service.getAtRiskHotspots(null, null, null);

        assertThat(hotspots).extracting(AtRiskHotspotDto::getFacilityId)
                .containsExactly("FID-MOST", "FID-TIE-WORSE", "FID-TIE-A", "FID-TIE-B", "FID-FEW");
    }

    @Test
    void aHotspotSaysWhenAnotherFacilityCarriesItsName() {
        when(stepInstanceRepository.findAtRiskHotspotCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-1", 1L, 0L, 0L},
                new Object[]{"FID-3", 1L, 0L, 0L}));
        // FID-2 has no hotspot row, but its name still makes FID-1's shared
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-1", "Kanja Health Centre", ""},
                new Object[]{"FID-2", " kanja health centre", ""},
                new Object[]{"FID-3", "Embu Dispensary", ""}));

        List<AtRiskHotspotDto> hotspots = service.getAtRiskHotspots(null, null, null);

        assertThat(hotspots).extracting(AtRiskHotspotDto::getFacilityId, AtRiskHotspotDto::isNameShared)
                .containsExactlyInAnyOrder(tuple("FID-1", true), tuple("FID-3", false));
    }
}
