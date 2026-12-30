package org.openphc.cce.insights.web.controller;

import org.openphc.cce.insights.domain.repository.FacilityScope;
import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.service.DeviationAnalyticsService;
import org.openphc.cce.insights.web.dto.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1/insights")
@RequiredArgsConstructor
public class DeviationController {

    private final DeviationAnalyticsService deviationAnalyticsService;

    @GetMapping("/deviations")
    public ResponseEntity<ApiResponse<List<DeviationDto>>> getDeviations(
            @RequestParam(required = false) String deviationType,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) UUID protocolDefinitionId,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(required = false) String patientId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String cursor) {
        String scope = FacilityScope.of(facilityId, county);
        // The cursor is the offset of the page's first deviation, as the protocol patient list's is.
        int offset = 0;
        if (cursor != null && !cursor.isEmpty()) {
            try { offset = Math.max(0, Integer.parseInt(cursor)); } catch (NumberFormatException ignored) {}
        }
        var page = deviationAnalyticsService.getDeviations(
                deviationType, scope, protocolDefinitionId, patientId, startDate, endDate, limit, offset);
        boolean hasMore = offset + page.items().size() < page.total();
        var pagination = PaginationDto.builder()
                .limit(limit)
                .nextCursor(hasMore ? String.valueOf(offset + page.items().size()) : null)
                .hasMore(hasMore)
                .total(page.total())
                .build();
        return ResponseEntity.ok(ApiResponse.page(page.items(), pagination));
    }

    @GetMapping("/deviations/trends")
    public ResponseEntity<ApiResponse<DeviationTrendDto>> getDeviationTrends(
            @RequestParam(defaultValue = "weekly") String interval,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) UUID protocolDefinitionId,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        DeviationTrendDto trends = deviationAnalyticsService.getDeviationTrends(
                interval, startDate, endDate, scope);
        return ResponseEntity.ok(ApiResponse.ok(trends));
    }

    @GetMapping("/deviations/intelligence-summary")
    public ResponseEntity<ApiResponse<DeviationIntelligenceSummaryDto>> getIntelligenceSummary(
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county) {
        DeviationIntelligenceSummaryDto summary = deviationAnalyticsService.getIntelligenceSummary(
                startDate, endDate, FacilityScope.of(facilityId, county));
        return ResponseEntity.ok(ApiResponse.ok(summary));
    }

    @GetMapping("/deviations/by-action")
    public ResponseEntity<ApiResponse<List<DeviationByActionDto>>> getDeviationsByAction(
            @RequestParam(required = false) UUID protocolDefinitionId,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county) {
        List<DeviationByActionDto> results = deviationAnalyticsService.getDeviationsByAction(
                protocolDefinitionId, startDate, endDate, FacilityScope.of(facilityId, county));
        return ResponseEntity.ok(ApiResponse.ok(results));
    }

    @GetMapping("/deviations/resolution-rate")
    public ResponseEntity<ApiResponse<DeviationResolutionDto>> getResolutionRate(
            @RequestParam(required = false) UUID protocolDefinitionId,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county) {
        DeviationResolutionDto result = deviationAnalyticsService.getResolutionRate(
                protocolDefinitionId, startDate, endDate, FacilityScope.of(facilityId, county));
        return ResponseEntity.ok(ApiResponse.ok(result));
    }
}
