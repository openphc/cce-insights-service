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
import org.openphc.cce.insights.web.dto.FacilityRankingDto;

/** Facilities from the facility table are listed whether or not they sent events. The repositories are mocked. */
class FacilityRankingServiceTest {

    private final MatcherEventLogRepository matcherEventLogRepository = mock(MatcherEventLogRepository.class);
    private final DeviationRepository deviationRepository = mock(DeviationRepository.class);
    private final StepInstanceRepository stepInstanceRepository = mock(StepInstanceRepository.class);
    private final FacilityRankingService service =
            new FacilityRankingService(matcherEventLogRepository, deviationRepository, stepInstanceRepository);

    @BeforeEach
    void noActivityByDefault() {
        when(matcherEventLogRepository.findFacilityEventCounts(any(), any(), any())).thenReturn(List.of());
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.of());
        when(matcherEventLogRepository.findActivePatientsByFacility(any(), any(), any())).thenReturn(List.of());
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.of());
        when(deviationRepository.countDeviationsByFacility(any(), any(), any())).thenReturn(List.of());
        when(stepInstanceRepository.findStepComplianceByFacility(any(), any(), any())).thenReturn(List.of());
        when(stepInstanceRepository.findReferralEventCountsByFacility(any(), any(), any())).thenReturn(List.of());
    }

    @Test
    void aRegisteredFacilityWithNoActivityIsListedAsInactiveWithNoScore() {
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-14-114740-0", "Embu County Referral Hospital", "Embu County"}));

        List<FacilityRankingDto> rankings = service.getRankings(null, null, "complianceRate", "desc", 50, null);

        assertThat(rankings).singleElement().satisfies(facility -> {
            assertThat(facility.isActive()).isFalse();
            assertThat(facility.getComplianceRate()).isNull();
            assertThat(facility.getRank()).isZero();
            assertThat(facility.getFacilityName()).isEqualTo("Embu County Referral Hospital");
            assertThat(facility.getDistrictName()).isEqualTo("Embu County");
        });
    }

    @Test
    void activeFacilitiesAreRankedFirstAndInactiveOnesFollowInNameOrder() {
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-B", "Zeta Dispensary", "Embu County"},
                new Object[]{"FID-C", "Alpha Dispensary", "Embu County"},
                new Object[]{"FID-A", "Kanja Health Centre", "Embu County"}));
        when(matcherEventLogRepository.findFacilityEventCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-A", 1L, 4L}));
        when(stepInstanceRepository.findStepComplianceByFacility(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-A", 4L, 3L}));

        // Ascending order must not move inactive facilities ahead of active ones.
        List<FacilityRankingDto> rankings = service.getRankings(null, null, "complianceRate", "asc", 50, null);

        assertThat(rankings)
                .extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::getRank,
                        FacilityRankingDto::isActive, FacilityRankingDto::getComplianceRate)
                .containsExactly(
                        tuple("FID-A", 1, true, 75.0),
                        tuple("FID-C", 0, false, null),
                        tuple("FID-B", 0, false, null));
    }

    @Test
    void aFacilitySeenOnlyInEventsIsStillListedUnderItsEventName() {
        when(matcherEventLogRepository.findFacilityEventCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-UNREGISTERED", 1L, 2L}));
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-UNREGISTERED", "Name From Encounter"}));

        List<FacilityRankingDto> rankings = service.getRankings(null, null, "complianceRate", "desc", 50, null);

        assertThat(rankings).singleElement().satisfies(facility -> {
            assertThat(facility.isActive()).isTrue();
            assertThat(facility.getFacilityName()).isEqualTo("Name From Encounter");
            assertThat(facility.getDistrictName()).isNull();
        });
    }

    @Test
    void theFacilityTableNameWinsOverTheEventNameAndABlankOneFallsBack() {
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-NAMED", "Table Name", ""},
                new Object[]{"FID-BLANK", "", ""}));
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-NAMED", "Event Name"},
                new Object[]{"FID-BLANK", "Event Name For Blank"}));

        List<FacilityRankingDto> rankings = service.getRankings(null, null, "complianceRate", "desc", 50, null);

        assertThat(rankings)
                .extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::getFacilityName,
                        FacilityRankingDto::getDistrictName)
                .containsExactlyInAnyOrder(
                        tuple("FID-NAMED", "Table Name", null),
                        tuple("FID-BLANK", "Event Name For Blank", null));
    }

    @Test
    void theLimitCountsInactiveFacilitiesToo() {
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-1", "One", ""},
                new Object[]{"FID-2", "Two", ""},
                new Object[]{"FID-3", "Three", ""}));

        assertThat(service.getRankings(null, null, "complianceRate", "desc", 2, null)).hasSize(2);
    }

    @Test
    void theFullRankingListsEveryFacilityAndBreaksTiesById() {
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-Z", "Same Score Z", ""},
                new Object[]{"FID-A", "Same Score A", ""},
                new Object[]{"FID-Q", "Quiet", ""},
                new Object[]{"FID-P", "Quiet", ""}));
        // Z and A are active with no steps, so both score 100%: the tie goes by ID
        when(matcherEventLogRepository.findFacilityEventCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-Z", 1L, 4L},
                new Object[]{"FID-A", 1L, 4L}));

        List<FacilityRankingDto> ranking = service.getFullRanking(null, null, "complianceRate", "desc", null);

        assertThat(ranking)
                .extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::getRank)
                .containsExactly(tuple("FID-A", 1), tuple("FID-Z", 2), tuple("FID-P", 0), tuple("FID-Q", 0));
    }

    @Test
    void aFacilitySaysWhenAnotherCarriesItsName() {
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-1", "Kanja Health Centre", ""},
                new Object[]{"FID-2", "KANJA HEALTH CENTRE ", ""},
                new Object[]{"FID-3", "Embu Dispensary", ""}));

        List<FacilityRankingDto> ranking = service.getFullRanking(null, null, "complianceRate", "desc", null);

        assertThat(ranking).extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::isNameShared)
                .containsExactlyInAnyOrder(tuple("FID-1", true), tuple("FID-2", true), tuple("FID-3", false));
    }
}
