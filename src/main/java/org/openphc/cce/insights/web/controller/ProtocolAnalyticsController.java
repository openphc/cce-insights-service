package org.openphc.cce.insights.web.controller;

import org.openphc.cce.insights.domain.repository.FacilityScope;
import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.service.ProtocolAnalyticsService;
import org.openphc.cce.insights.web.dto.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1/insights/protocols")
@RequiredArgsConstructor
public class ProtocolAnalyticsController {

    private final ProtocolAnalyticsService protocolAnalyticsService;

    @GetMapping("/{protocolDefinitionId}/action-order")
    public ResponseEntity<ApiResponse<List<ActionOrderEntryDto>>> getActionOrder(
            @PathVariable UUID protocolDefinitionId) {
        List<ActionOrderEntryDto> entries = protocolAnalyticsService.getActionOrder(protocolDefinitionId);
        return ResponseEntity.ok(ApiResponse.ok(entries));
    }

    @GetMapping("/{protocolDefinitionId}/step-analytics")
    public ResponseEntity<ApiResponse<StepAnalyticsDto>> getStepAnalytics(
            @PathVariable UUID protocolDefinitionId,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        StepAnalyticsDto analytics = protocolAnalyticsService.getStepAnalytics(
                protocolDefinitionId, scope, startDate, endDate);
        return ResponseEntity.ok(ApiResponse.ok(analytics));
    }

    @GetMapping("/{protocolDefinitionId}/completion-funnel")
    public ResponseEntity<ApiResponse<CompletionFunnelDto>> getCompletionFunnel(
            @PathVariable UUID protocolDefinitionId,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        CompletionFunnelDto funnel = protocolAnalyticsService.getCompletionFunnel(
                protocolDefinitionId, startDate, endDate, scope);
        return ResponseEntity.ok(ApiResponse.ok(funnel));
    }

    @GetMapping("/{protocolDefinitionId}/outcome-distribution")
    public ResponseEntity<ApiResponse<OutcomeDistributionDto>> getOutcomeDistribution(
            @PathVariable UUID protocolDefinitionId,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        OutcomeDistributionDto distribution = protocolAnalyticsService.getOutcomeDistribution(
                protocolDefinitionId, startDate, endDate, scope);
        return ResponseEntity.ok(ApiResponse.ok(distribution));
    }

    @GetMapping("/{protocolDefinitionId}/enrollment-trends")
    public ResponseEntity<ApiResponse<EnrollmentTrendDto>> getEnrollmentTrends(
            @PathVariable UUID protocolDefinitionId,
            @RequestParam(defaultValue = "weekly") String interval,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        EnrollmentTrendDto trends = protocolAnalyticsService.getEnrollmentTrends(
                protocolDefinitionId, interval, startDate, endDate, scope);
        return ResponseEntity.ok(ApiResponse.ok(trends));
    }
}
