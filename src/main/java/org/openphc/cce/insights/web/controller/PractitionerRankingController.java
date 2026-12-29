package org.openphc.cce.insights.web.controller;

import org.openphc.cce.insights.domain.repository.FacilityScope;
import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.service.PractitionerRankingService;
import org.openphc.cce.insights.web.dto.ApiResponse;
import org.openphc.cce.insights.web.dto.PractitionerRankingDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1/insights/practitioners")
@RequiredArgsConstructor
public class PractitionerRankingController {

    private final PractitionerRankingService practitionerRankingService;

    @GetMapping("/ranking")
    public ResponseEntity<ApiResponse<List<PractitionerRankingDto>>> getPractitionerRanking(
            @RequestParam(defaultValue = "complianceRate") String rankBy,
            @RequestParam(defaultValue = "desc") String order,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) UUID protocolDefinitionId) {
        String scope = FacilityScope.of(facilityId, county);
        List<PractitionerRankingDto> rankings = practitionerRankingService.getRankings(
                rankBy, order, limit, startDate, endDate, scope, protocolDefinitionId);
        return ResponseEntity.ok(ApiResponse.ok(rankings));
    }
}
