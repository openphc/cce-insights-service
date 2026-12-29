package org.openphc.cce.insights.web.controller;

import org.openphc.cce.insights.domain.repository.FacilityScope;
import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.service.DashboardService;
import org.openphc.cce.insights.service.HandoffMetricsService;
import org.openphc.cce.insights.web.dto.ApiResponse;
import org.openphc.cce.insights.web.dto.DashboardComplianceSummaryDto;
import org.openphc.cce.insights.web.dto.DashboardOverviewDto;
import org.openphc.cce.insights.web.dto.HandoffMetricDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/v1/insights/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;
    private final HandoffMetricsService handoffMetricsService;

    @GetMapping("/overview")
    public ResponseEntity<ApiResponse<DashboardOverviewDto>> getOverview(
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        DashboardOverviewDto overview = dashboardService.getOverview(scope, startDate, endDate);
        return ResponseEntity.ok(ApiResponse.ok(overview));
    }

    @GetMapping("/compliance-summary")
    public ResponseEntity<ApiResponse<DashboardComplianceSummaryDto>> getComplianceSummary(
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county) {
        DashboardComplianceSummaryDto summary = dashboardService.getComplianceSummary(
                startDate, endDate, FacilityScope.of(facilityId, county));
        return ResponseEntity.ok(ApiResponse.ok(summary));
    }

    /** Deviations per hand-off (cce.insights.handoffs), for the hand-offs due within [startDate, endDate]. */
    @GetMapping("/handoffs")
    public ResponseEntity<ApiResponse<List<HandoffMetricDto>>> getHandoffs(
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county) {
        return ResponseEntity.ok(ApiResponse.ok(handoffMetricsService.getHandoffMetrics(
                startDate, endDate, FacilityScope.of(facilityId, county))));
    }
}
