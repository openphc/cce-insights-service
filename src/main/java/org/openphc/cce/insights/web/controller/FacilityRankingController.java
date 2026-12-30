package org.openphc.cce.insights.web.controller;

import org.openphc.cce.insights.domain.repository.FacilityScope;
import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.service.FacilityRankingService;
import org.openphc.cce.insights.web.OffsetPage;
import org.openphc.cce.insights.web.dto.ApiResponse;
import org.openphc.cce.insights.web.dto.FacilityRankingDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1/insights/facilities")
@RequiredArgsConstructor
public class FacilityRankingController {

    private final FacilityRankingService facilityRankingService;

    /**
     * One page of the facility ranking. The cursor is the offset of the page's first facility, and
     * the pagination gives the total, after the search. The search matches a facility's name or ID,
     * ignoring case, and a facility keeps the rank it has in the whole ranking. The global Facility
     * and County filters ({@link FacilityScope}) narrow the list the same way, before the search.
     */
    @GetMapping("/ranking")
    public ResponseEntity<ApiResponse<List<FacilityRankingDto>>> getFacilityRanking(
            @RequestParam(required = false) UUID protocolDefinitionId,
            @RequestParam(defaultValue = "complianceRate") String rankBy,
            @RequestParam(defaultValue = "desc") String order,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county) {
        String scope = FacilityScope.of(facilityId, county);
        List<FacilityRankingDto> ranking = facilityRankingService.getFullRanking(
                startDate, endDate, rankBy, order, protocolDefinitionId).stream()
                .filter(f -> FacilityScope.includes(scope, f.getFacilityId(), f.getDistrictName()))
                .toList();
        List<FacilityRankingDto> found = OffsetPage.matching(ranking, search,
                FacilityRankingDto::getFacilityName, FacilityRankingDto::getFacilityId);
        OffsetPage<FacilityRankingDto> page = OffsetPage.of(found, limit, cursor);
        return ResponseEntity.ok(ApiResponse.page(page.items(), page.pagination()));
    }
}
