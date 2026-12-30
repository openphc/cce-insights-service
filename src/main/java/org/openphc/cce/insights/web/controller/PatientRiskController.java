package org.openphc.cce.insights.web.controller;

import org.openphc.cce.insights.domain.repository.FacilityScope;
import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.service.PatientRiskService;
import org.openphc.cce.insights.web.OffsetPage;
import org.openphc.cce.insights.web.dto.ApiResponse;
import org.openphc.cce.insights.web.dto.AtRiskHotspotDto;
import org.openphc.cce.insights.web.dto.RepeatDeviationPatientDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1/insights/patients")
@RequiredArgsConstructor
public class PatientRiskController {

    private final PatientRiskService patientRiskService;

    /**
     * The facilities with the most non-compliant patients, worst first: in one protocol's
     * enrolments when {@code protocolDefinitionId} is sent, in every protocol's otherwise. Paging only when asked:
     * with neither a limit nor a cursor the whole list comes back as one page, as it always did.
     * The cursor is the offset of the page's first facility, and the pagination gives the total,
     * after the search, which matches a facility's name or ID, ignoring case. The global Facility
     * and County filters ({@link FacilityScope}) narrow the list before the search.
     */
    @GetMapping("/at-risk-hotspots")
    public ResponseEntity<ApiResponse<List<AtRiskHotspotDto>>> getAtRiskHotspots(
            @RequestParam(required = false) UUID protocolDefinitionId,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county) {
        String scope = FacilityScope.of(facilityId, county);
        List<AtRiskHotspotDto> inScope = patientRiskService.getAtRiskHotspots(protocolDefinitionId, startDate, endDate).stream()
                .filter(h -> FacilityScope.includes(scope, h.getFacilityId(), h.getDistrictName()))
                .toList();
        List<AtRiskHotspotDto> found = OffsetPage.matching(inScope, search,
                AtRiskHotspotDto::getFacilityName, AtRiskHotspotDto::getFacilityId);
        boolean pagingAsked = limit != null || (cursor != null && !cursor.isBlank());
        OffsetPage<AtRiskHotspotDto> page = pagingAsked
                ? OffsetPage.of(found, limit != null ? limit : 50, cursor)
                : OffsetPage.whole(found);
        return ResponseEntity.ok(ApiResponse.page(page.items(), page.pagination()));
    }

    @GetMapping("/repeat-deviations")
    public ResponseEntity<ApiResponse<List<RepeatDeviationPatientDto>>> getRepeatDeviations(
            @RequestParam(defaultValue = "3") int minDeviations,
            @RequestParam(required = false) String facilityId,
            @RequestParam(required = false) String county,
            @RequestParam(required = false) UUID protocolDefinitionId,
            @RequestParam(required = false) OffsetDateTime startDate,
            @RequestParam(required = false) OffsetDateTime endDate,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String cursor) {
        String scope = FacilityScope.of(facilityId, county);
        List<RepeatDeviationPatientDto> patients = patientRiskService.getRepeatDeviationPatients(
                minDeviations, startDate, endDate, scope);
        return ResponseEntity.ok(ApiResponse.ok(patients));
    }
}
