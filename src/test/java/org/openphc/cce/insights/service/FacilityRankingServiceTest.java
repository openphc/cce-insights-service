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
import org.openphc.cce.insights.domain.repository.ProtocolInstanceRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.openphc.cce.insights.web.dto.FacilityRankingDto;

/** Facilities from the facility table are listed whether or not they sent events. The repositories are mocked. */
class FacilityRankingServiceTest {

    private final MatcherEventLogRepository matcherEventLogRepository = mock(MatcherEventLogRepository.class);
    private final DeviationRepository deviationRepository = mock(DeviationRepository.class);
    private final StepInstanceRepository stepInstanceRepository = mock(StepInstanceRepository.class);
    private final ProtocolInstanceRepository protocolInstanceRepository = mock(ProtocolInstanceRepository.class);
    private final FacilityRankingService service = new FacilityRankingService(
            matcherEventLogRepository, deviationRepository, stepInstanceRepository, protocolInstanceRepository);

    @BeforeEach
    void noActivityByDefault() {
        when(matcherEventLogRepository.findFacilityEventCounts(any(), any(), any())).thenReturn(List.of());
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.of());
        when(protocolInstanceRepository.countEnrolmentsByFacility(any(), any(), any())).thenReturn(List.of());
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
    void anUnregisteredFacilityWithEventsButNoneInTheProtocolIsListedAsInactive() {
        when(matcherEventLogRepository.findDistinctFacilityIds()).thenReturn(List.of("KE-SHRF-D601602F"));

        List<FacilityRankingDto> rankings = service.getFullRanking(
                null, null, "complianceRate", "desc", java.util.UUID.randomUUID());

        assertThat(rankings).singleElement().satisfies(facility -> {
            assertThat(facility.getFacilityId()).isEqualTo("KE-SHRF-D601602F");
            assertThat(facility.isActive()).isFalse();
            assertThat(facility.getRank()).isZero();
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
        // Z and A score the same: the tie goes by ID
        when(stepInstanceRepository.findStepComplianceByFacility(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-Z", 4L, 2L},
                new Object[]{"FID-A", 4L, 2L}));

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

    @Test
    void anActiveFacilityWithNoStepsHasNoScoreAndFollowsTheScoredOnesUnranked() {
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EVENTS-ONLY", "Events Only Dispensary", ""},
                new Object[]{"FID-LOW", "Low Health Centre", ""},
                new Object[]{"FID-QUIET", "Quiet Dispensary", ""}));
        when(matcherEventLogRepository.findFacilityEventCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EVENTS-ONLY", 0L, 37L},
                new Object[]{"FID-LOW", 1L, 5L}));
        when(stepInstanceRepository.findStepComplianceByFacility(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-LOW", 10L, 1L}));

        // Best first: a facility with events but no steps must not top the list at 100%
        List<FacilityRankingDto> ranking = service.getFullRanking(null, null, "complianceRate", "desc", null);

        assertThat(ranking)
                .extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::getRank,
                        FacilityRankingDto::isActive, FacilityRankingDto::getComplianceRate)
                .containsExactly(
                        tuple("FID-LOW", 1, true, 10.0),
                        tuple("FID-EVENTS-ONLY", 0, true, null),
                        tuple("FID-QUIET", 0, false, null));
    }

    @Test
    void rankedByDeviationsAnActiveFacilityWithNoStepsIsStillRanked() {
        when(matcherEventLogRepository.findFacilityEventCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-EVENTS-ONLY", 0L, 37L},
                new Object[]{"FID-LOW", 1L, 5L}));
        when(stepInstanceRepository.findStepComplianceByFacility(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-LOW", 10L, 1L}));
        when(deviationRepository.countDeviationsByFacility(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-LOW", 3L}));

        List<FacilityRankingDto> ranking = service.getFullRanking(null, null, "deviationCount", "desc", null);

        assertThat(ranking).extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::getRank)
                .containsExactly(tuple("FID-LOW", 1), tuple("FID-EVENTS-ONLY", 2));
    }

    @Test
    void eventVolumeIsNoLongerASortAndFallsBackToCompliance() {
        when(matcherEventLogRepository.findFacilityEventCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-BUSY", 1L, 90L},
                new Object[]{"FID-GOOD", 1L, 5L}));
        when(stepInstanceRepository.findStepComplianceByFacility(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-BUSY", 10L, 1L},
                new Object[]{"FID-GOOD", 10L, 9L}));

        List<FacilityRankingDto> ranking = service.getFullRanking(null, null, "eventVolume", "desc", null);

        assertThat(ranking).extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::getRank)
                .containsExactly(tuple("FID-GOOD", 1), tuple("FID-BUSY", 2));
    }

    @Test
    void aFacilityCountsTheEnrolmentsOfThePatientsSeenAtItsId() {
        // One patient seen at both IDs of a facility counts at both
        when(protocolInstanceRepository.countEnrolmentsByFacility(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-07-115006-4", 18L},
                new Object[]{"KE-SHRF-8EE12770", 30L}));
        when(stepInstanceRepository.findStepComplianceByFacility(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"FID-07-115006-4", 23L, 14L},
                new Object[]{"KE-SHRF-8EE12770", 70L, 33L}));

        List<FacilityRankingDto> ranking = service.getFullRanking(null, null, "complianceRate", "desc", null);

        assertThat(ranking)
                .extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::getTotalEnrollments,
                        FacilityRankingDto::getComplianceRate)
                .containsExactly(
                        tuple("FID-07-115006-4", 18L, 60.9),
                        tuple("KE-SHRF-8EE12770", 30L, 47.1));
    }

    @Test
    void byNameSameNamesSitTogetherInactiveOnesIncludedAndEachKeepsItsComplianceRank() {
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FID-2", "Kanja Health Centre", ""},
                new Object[]{"KE-1", "KANJA HEALTH CENTRE ", ""},
                new Object[]{"FID-9", "Alpha Dispensary", ""},
                new Object[]{"FID-5", "Zeta Dispensary", ""}));
        // Zeta scores best, Kanja's KE-1 next; FID-2 and Alpha have no activity, so no rank
        when(matcherEventLogRepository.findFacilityEventCounts(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"KE-1", 1L, 4L},
                new Object[]{"FID-5", 1L, 4L}));
        when(stepInstanceRepository.findStepComplianceByFacility(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"KE-1", 10L, 5L},
                new Object[]{"FID-5", 10L, 9L}));

        List<FacilityRankingDto> aToZ = service.getFullRanking(null, null, FacilityRankingService.FACILITY_NAME, "asc", null);
        List<FacilityRankingDto> zToA = service.getFullRanking(null, null, FacilityRankingService.FACILITY_NAME, "desc", null);

        assertThat(aToZ)
                .extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::getRank)
                .containsExactly(tuple("FID-9", 0), tuple("FID-2", 0), tuple("KE-1", 2), tuple("FID-5", 1));
        // Reversed by name, but the same name still goes by ID
        assertThat(zToA)
                .extracting(FacilityRankingDto::getFacilityId, FacilityRankingDto::getRank)
                .containsExactly(tuple("FID-5", 1), tuple("FID-2", 0), tuple("KE-1", 2), tuple("FID-9", 0));
    }
}
