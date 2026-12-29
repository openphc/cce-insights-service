package org.openphc.cce.insights.web.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.service.FacilityRankingService;
import org.openphc.cce.insights.service.PatientRiskService;
import org.openphc.cce.insights.web.dto.ApiResponse;
import org.openphc.cce.insights.web.dto.AtRiskHotspotDto;
import org.openphc.cce.insights.web.dto.FacilityRankingDto;

/**
 * The facility ranking and the non-compliant hotspots are paged by the service: the cursor is the
 * offset of the page's first facility, the pagination carries the total, and a search keeps each
 * facility's rank.
 */
class FacilityPagingControllerTest {

    private final FacilityRankingService rankingService = mock(FacilityRankingService.class);
    private final PatientRiskService riskService = mock(PatientRiskService.class);
    private final FacilityRankingController rankingController = new FacilityRankingController(rankingService);
    private final PatientRiskController riskController = new PatientRiskController(riskService);

    private static List<FacilityRankingDto> ranking(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> FacilityRankingDto.builder()
                .rank(i).facilityId("FID-" + i).facilityName((i == 7 ? "Kanja" : "Facility") + " " + i)
                .districtName(i % 2 == 0 ? "Garissa County" : "Embu County").build()).toList();
    }

    private static List<AtRiskHotspotDto> hotspots(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> AtRiskHotspotDto.builder()
                .facilityId("FID-" + i).facilityName("Facility " + i)
                .districtName(i <= 5 ? "Garissa County" : null).build()).toList();
    }

    private ApiResponse<List<FacilityRankingDto>> rankingPage(int limit, String cursor, String search) {
        when(rankingService.getFullRanking(any(), any(), any(), any(), any())).thenReturn(ranking(40));
        return rankingController.getFacilityRanking(null, "complianceRate", "desc", null, null, limit, cursor, search, null, null).getBody();
    }

    @Test
    void aRankingPageGivesItsFacilitiesTheNextOffsetAndTheTotal() {
        ApiResponse<List<FacilityRankingDto>> page = rankingPage(15, "15", null);

        assertThat(page.getData()).extracting(FacilityRankingDto::getRank).containsExactlyElementsOf(
                IntStream.rangeClosed(16, 30).boxed().toList());
        assertThat(page.getPagination().getNextCursor()).isEqualTo("30");
        assertThat(page.getPagination().getTotal()).isEqualTo(40L);
    }

    @Test
    void aRankingSearchMatchesNameOrIdAndKeepsTheRank() {
        ApiResponse<List<FacilityRankingDto>> byName = rankingPage(15, null, "kanja");
        ApiResponse<List<FacilityRankingDto>> byId = rankingPage(15, null, "fid-12");

        assertThat(byName.getData()).extracting(FacilityRankingDto::getRank).containsExactly(7);
        assertThat(byName.getPagination().getTotal()).isEqualTo(1L);
        assertThat(byId.getData()).extracting(FacilityRankingDto::getFacilityId).containsExactly("FID-12");
    }

    @Test
    void hotspotsComeWholeWhenNoPageIsAsked() {
        when(riskService.getAtRiskHotspots(any(), any(), any())).thenReturn(hotspots(23));

        ApiResponse<List<AtRiskHotspotDto>> all = riskController.getAtRiskHotspots(null, null, null, null, null, null, null, null).getBody();

        assertThat(all.getData()).hasSize(23);
        assertThat(all.getPagination().isHasMore()).isFalse();
        assertThat(all.getPagination().getTotal()).isEqualTo(23L);
    }

    @Test
    void hotspotsArePagedWhenALimitIsSent() {
        when(riskService.getAtRiskHotspots(any(), any(), any())).thenReturn(hotspots(23));

        ApiResponse<List<AtRiskHotspotDto>> last = riskController.getAtRiskHotspots(null, null, null, 10, "20", null, null, null).getBody();

        assertThat(last.getData()).extracting(AtRiskHotspotDto::getFacilityId).containsExactly("FID-21", "FID-22", "FID-23");
        assertThat(last.getPagination().isHasMore()).isFalse();
        assertThat(last.getPagination().getTotal()).isEqualTo(23L);
    }

    @Test
    void theRankingNarrowsToACountyBeforeTheSearchAndEachFacilityKeepsItsRank() {
        when(rankingService.getFullRanking(any(), any(), any(), any(), any())).thenReturn(ranking(40));

        ApiResponse<List<FacilityRankingDto>> garissa = rankingController.getFacilityRanking(
                null, "complianceRate", "desc", null, null, 5, null, null, null, "garissa county").getBody();

        assertThat(garissa.getData()).extracting(FacilityRankingDto::getRank).containsExactly(2, 4, 6, 8, 10);
        assertThat(garissa.getPagination().getTotal()).isEqualTo(20L);
    }

    @Test
    void theRankingNarrowsToOneFacility() {
        when(rankingService.getFullRanking(any(), any(), any(), any(), any())).thenReturn(ranking(40));

        ApiResponse<List<FacilityRankingDto>> one = rankingController.getFacilityRanking(
                null, "complianceRate", "desc", null, null, 15, null, null, "FID-7", "Garissa County").getBody();

        assertThat(one.getData()).extracting(FacilityRankingDto::getRank).containsExactly(7);
        assertThat(one.getPagination().getTotal()).isEqualTo(1L);
    }

    @Test
    void hotspotsNarrowToACountyAndFacilitiesWithNoCountyAreLeftOut() {
        when(riskService.getAtRiskHotspots(any(), any(), any())).thenReturn(hotspots(23));

        ApiResponse<List<AtRiskHotspotDto>> garissa = riskController.getAtRiskHotspots(
                null, null, null, null, null, null, null, "Garissa County").getBody();

        assertThat(garissa.getData()).extracting(AtRiskHotspotDto::getFacilityId)
                .containsExactly("FID-1", "FID-2", "FID-3", "FID-4", "FID-5");
    }
}
