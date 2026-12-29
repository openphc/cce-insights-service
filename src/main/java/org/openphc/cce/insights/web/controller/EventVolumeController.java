package org.openphc.cce.insights.web.controller;

import org.openphc.cce.insights.domain.repository.FacilityScope;
import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.service.EventVolumeService;
import org.openphc.cce.insights.web.CursorPage;
import org.openphc.cce.insights.web.OffsetPage;
import org.openphc.cce.insights.web.dto.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/v1/insights/events")
@RequiredArgsConstructor
public class EventVolumeController {

    private final EventVolumeService eventVolumeService;

    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<EventVolumeSummaryDto>> getSummary(
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        EventVolumeSummaryDto summary = eventVolumeService.getSummary(scope, source, startDate, endDate);
        return ResponseEntity.ok(ApiResponse.ok(summary));
    }

    @GetMapping("/trends")
    public ResponseEntity<ApiResponse<EventVolumeTrendDto>> getTrends(
            @RequestParam(defaultValue = "weekly") String interval,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        EventVolumeTrendDto trends = eventVolumeService.getTrends(
                interval, startDate, endDate, scope, source, resourceType);
        return ResponseEntity.ok(ApiResponse.ok(trends));
    }

    @GetMapping("/by-resource-type")
    public ResponseEntity<ApiResponse<List<ResourceTypeCountDto>>> getByResourceType(
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        List<ResourceTypeCountDto> counts = eventVolumeService.getByResourceType(scope, source, startDate, endDate);
        return ResponseEntity.ok(ApiResponse.ok(counts));
    }

    @GetMapping("/by-facility")
    public ResponseEntity<ApiResponse<List<FacilityEventCountDto>>> getByFacility(
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) String search) {
        List<FacilityEventCountDto> counts = eventVolumeService.getByFacility(
                resourceType, startDate, endDate, FacilityScope.of(facilityId, county));
        // The search keeps the facilities whose name or ID contains it, before the paging.
        List<FacilityEventCountDto> found = OffsetPage.matching(counts, search,
                FacilityEventCountDto::getFacilityName, FacilityEventCountDto::getFacilityId);
        // Paging only when asked: the dashboard reads this list whole, with no limit.
        CursorPage<FacilityEventCountDto> page =
                CursorPage.ofOptIn(found, FacilityEventCountDto::getFacilityId, limit, cursor);
        return ResponseEntity.ok(ApiResponse.page(page.items(), page.pagination()));
    }

    @GetMapping("/by-practitioner")
    public ResponseEntity<ApiResponse<List<PractitionerEventCountDto>>> getByPractitioner(
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String search) {
        String scope = FacilityScope.of(facilityId, county);
        List<PractitionerEventCountDto> counts =
                eventVolumeService.getByPractitioner(scope, resourceType, startDate, endDate);
        // The search keeps the practitioners whose display name or reference contains it, before the paging.
        List<PractitionerEventCountDto> found = OffsetPage.matching(counts, search,
                PractitionerEventCountDto::getPractitionerDisplay, PractitionerEventCountDto::getPractitionerRef);
        CursorPage<PractitionerEventCountDto> page =
                CursorPage.of(found, PractitionerEventCountDto::getPractitionerRef, limit, cursor);
        return ResponseEntity.ok(ApiResponse.page(page.items(), page.pagination()));
    }

    @GetMapping("/by-source")
    public ResponseEntity<ApiResponse<List<SourceSystemCountDto>>> getBySource(
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate) {
        String scope = FacilityScope.of(facilityId, county);
        List<SourceSystemCountDto> counts = eventVolumeService.getBySource(scope, startDate, endDate);
        return ResponseEntity.ok(ApiResponse.ok(counts));
    }

    @GetMapping("/source-comparison")
    public ResponseEntity<ApiResponse<SourceComparisonDto>> compareSourceSystems(
            @RequestParam String sourceA,
            @RequestParam String sourceB,
            @RequestParam(defaultValue = "300") long windowSeconds,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(defaultValue = "20") int sampleLimit) {
        String scope = FacilityScope.of(facilityId, county);
        SourceComparisonDto result = eventVolumeService.compareSourceSystems(
                sourceA, sourceB, windowSeconds, scope, startDate, endDate,
                Math.min(sampleLimit, 100));
        return ResponseEntity.ok(ApiResponse.ok(result));
    }
}
