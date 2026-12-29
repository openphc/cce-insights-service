package org.openphc.cce.insights.service;

import org.openphc.cce.insights.domain.repository.FacilityScope;
import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.domain.repository.DeviationRepository;
import org.openphc.cce.insights.domain.repository.InboundEventRepository;
import org.openphc.cce.insights.domain.repository.ProtocolInstanceRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.openphc.cce.insights.web.dto.DashboardComplianceSummaryDto;
import org.openphc.cce.insights.web.dto.DashboardOverviewDto;
import org.openphc.cce.insights.web.dto.FacilityRankingDto;
import org.openphc.cce.insights.web.dto.PractitionerRankingDto;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DashboardService {

    private final InboundEventRepository inboundEventRepository;
    private final ProtocolInstanceRepository protocolInstanceRepository;
    private final DeviationRepository deviationRepository;
    private final StepInstanceRepository stepInstanceRepository;
    private final FacilityRankingService facilityRankingService;
    private final PractitionerRankingService practitionerRankingService;
    private final DeviationAnalyticsService deviationAnalyticsService;

    @Cacheable(value = "metrics", key = "'dashboard-overview-' + #facilityId + '-' + #startDate + '-' + #endDate")
    public DashboardOverviewDto getOverview(String facilityId,
                                             OffsetDateTime startDate,
                                             OffsetDateTime endDate) {
        // Patients received via HIE (source = 'ebuzima')
        long patientsFromHIE = inboundEventRepository.countDistinctPatientSubjectsBySource(
                "ebuzima", facilityId, startDate, endDate);

        // Patients from E-Buzima EMR direct (source = 'ebuzima-direct') — pending integration
        long totalPatientsEBuzima = inboundEventRepository.countDistinctPatientSubjectsBySource(
                "ebuzima-direct", facilityId, startDate, endDate);

        long activeFacilities = inboundEventRepository.countDistinctActiveFacilities(
                startDate, endDate, facilityId);

        // Total events from ebuzima source (HIE event count for Data Flow Validation)
        long hieEventCount = inboundEventRepository.countEventsBySource(
                "ebuzima", facilityId, startDate, endDate);

        double transmissionRate = totalPatientsEBuzima > 0
                ? Math.round((double) patientsFromHIE / totalPatientsEBuzima * 1000.0) / 10.0
                : 0.0;

        // Deviation summary
        var intel = deviationAnalyticsService.getIntelligenceSummary(startDate, endDate, facilityId);
        long activeDeviations = intel.getTotalDeviations();
        long newDeviations24h = intel.getRecentActivity() != null
                ? intel.getRecentActivity().getLast24Hours() : 0;

        // Per-facility HIE patient counts
        Map<String, Long> facilityHIEPatients = new LinkedHashMap<>();
        for (Object[] row : inboundEventRepository.countDistinctPatientsBySourceGroupedByFacility(
                "ebuzima", startDate, endDate)) {
            facilityHIEPatients.put((String) row[0], ((Number) row[1]).longValue());
        }

        // Top 3 and Bottom 3 facilities by compliance rate. Rankings list the scored facilities
        // first, so dropping the rest leaves only facilities with steps to score.
        // Only the facilities in the facility scope (FacilityScope) take part.
        List<FacilityRankingDto> topFacilities = firstThreeScored(startDate, endDate, "desc", facilityId);
        List<FacilityRankingDto> bottomFacilities = firstThreeScored(startDate, endDate, "asc", facilityId);

        // Enrich facility rankings with HIE patient counts
        enrichFacilitiesWithHIE(topFacilities, facilityHIEPatients);
        enrichFacilitiesWithHIE(bottomFacilities, facilityHIEPatients);

        return DashboardOverviewDto.builder()
                .totalPatientsEBuzima(totalPatientsEBuzima)
                .patientsReceivedHIE(patientsFromHIE)
                .transmissionRate(transmissionRate)
                .activeFacilities(activeFacilities)
                .activeDeviations(activeDeviations)
                .newDeviations24h(newDeviations24h)
                .hieEventCount(hieEventCount)
                .topFacilities(topFacilities)
                .bottomFacilities(bottomFacilities)
                .build();
    }

    /**
     * Compliance headline for the patients enrolled within [startDate, endDate] (clinical
     * enrolled_at — same cohort as the compliance summary); facility and practitioner bands come
     * from their rankings over the same window. A null bound is open. {@code facilityId} is a
     * {@link FacilityScope}: the patients seen there, its facilities and its practitioners.
     */
    @Cacheable(value = "metrics", key = "'dashboard-compliance-summary-' + #startDate + '-' + #endDate + '-' + (#facilityId ?: 'all')")
    public DashboardComplianceSummaryDto getComplianceSummary(OffsetDateTime startDate, OffsetDateTime endDate,
                                                              String facilityId) {
        // Patient compliance
        long totalPatients = protocolInstanceRepository.countDistinctPatientsEnrolledWithin(startDate, endDate, facilityId);
        long patientsWithDeviations = deviationRepository.countDistinctPatientsWithDeviations(startDate, endDate, facilityId);
        long compliantPatients = totalPatients - patientsWithDeviations;
        double patientComplianceRate = totalPatients > 0
                ? Math.round((double) compliantPatients / totalPatients * 1000.0) / 10.0
                : 0.0;

        // Facility compliance — get all facilities (large limit). The total counts every known
        // facility; the compliance bands only count scored ones: active, with steps to score.
        List<FacilityRankingDto> allFacilities = facilityRankingService.getRankings(
                startDate, endDate, "complianceRate", "desc", 1000, null).stream()
                .filter(f -> FacilityScope.includes(facilityId, f.getFacilityId(), f.getDistrictName()))
                .toList();
        long totalFacilities = allFacilities.size();
        long activeFacilityCount = activeOnly(allFacilities).size();
        List<FacilityRankingDto> scoredFacilities = scoredOnly(allFacilities);
        long facilityAbove90 = scoredFacilities.stream()
                .filter(f -> f.getComplianceRate() > 90.0)
                .count();
        long facilityBetween75And90 = scoredFacilities.stream()
                .filter(f -> f.getComplianceRate() >= 75.0 && f.getComplianceRate() <= 90.0)
                .count();
        long facilityBelow75 = scoredFacilities.stream()
                .filter(f -> f.getComplianceRate() < 75.0)
                .count();

        // Practitioner compliance — get all practitioners (large limit)
        List<PractitionerRankingDto> allPractitioners = practitionerRankingService.getRankings(
                "complianceRate", "desc", 1000, startDate, endDate, facilityId, null);
        long totalPractitioners = allPractitioners.size();
        // The bands only count practitioners with steps to score
        List<PractitionerRankingDto> scoredPractitioners = allPractitioners.stream()
                .filter(p -> p.getComplianceRate() != null)
                .collect(Collectors.toList());
        long practitionerAbove90 = scoredPractitioners.stream()
                .filter(p -> p.getComplianceRate() > 90.0)
                .count();
        long practitionerBetween75And90 = scoredPractitioners.stream()
                .filter(p -> p.getComplianceRate() >= 75.0 && p.getComplianceRate() <= 90.0)
                .count();
        long practitionerBelow75 = scoredPractitioners.stream()
                .filter(p -> p.getComplianceRate() < 75.0)
                .count();

        // Consent funnel (consent-request -> consent-verification), across all protocols
        Object[] consentRow = stepInstanceRepository.aggregateConsentMetrics(startDate, endDate, facilityId);
        long totalReceived = ((Number) consentRow[0]).longValue();
        long totalVerified = ((Number) consentRow[1]).longValue();
        double verificationRate = totalReceived > 0
                ? Math.round((double) totalVerified / totalReceived * 1000.0) / 10.0
                : 0.0;

        return DashboardComplianceSummaryDto.builder()
                .patients(DashboardComplianceSummaryDto.PatientComplianceDto.builder()
                        .trackedPatients(totalPatients)
                        .compliantPatients(compliantPatients)
                        .nonCompliantPatients(patientsWithDeviations)
                        .complianceRate(patientComplianceRate)
                        .build())
                .facilities(DashboardComplianceSummaryDto.FacilityComplianceDto.builder()
                        .trackedFacilities(totalFacilities)
                        .activeFacilities(activeFacilityCount)
                        .scoredFacilities(scoredFacilities.size())
                        .above90(facilityAbove90)
                        .between75And90(facilityBetween75And90)
                        .below75(facilityBelow75)
                        .build())
                .consent(DashboardComplianceSummaryDto.ConsentComplianceDto.builder()
                        .totalReceived(totalReceived)
                        .totalVerified(totalVerified)
                        .verificationRate(verificationRate)
                        .build())
                .practitioners(DashboardComplianceSummaryDto.PractitionerComplianceDto.builder()
                        .trackedPractitioners(totalPractitioners)
                        .scoredPractitioners(scoredPractitioners.size())
                        .above90(practitionerAbove90)
                        .between75And90(practitionerBetween75And90)
                        .below75(practitionerBelow75)
                        .build())
                .build();
    }

    private static List<FacilityRankingDto> activeOnly(List<FacilityRankingDto> facilities) {
        return facilities.stream().filter(FacilityRankingDto::isActive).collect(Collectors.toList());
    }

    /** Active facilities with steps to score; one with no steps has no compliance rate. */
    /** The first three facilities of the compliance ranking in {@code order} within the scope, scored ones only. */
    private List<FacilityRankingDto> firstThreeScored(OffsetDateTime startDate, OffsetDateTime endDate,
                                                      String order, String facilityId) {
        return scoredOnly(facilityRankingService.getFullRanking(startDate, endDate, "complianceRate", order, null)
                .stream()
                .filter(f -> FacilityScope.includes(facilityId, f.getFacilityId(), f.getDistrictName()))
                .limit(3)
                .toList());
    }

    private static List<FacilityRankingDto> scoredOnly(List<FacilityRankingDto> facilities) {
        return facilities.stream()
                .filter(f -> f.isActive() && f.getComplianceRate() != null)
                .collect(Collectors.toList());
    }

    private void enrichFacilitiesWithHIE(List<FacilityRankingDto> facilities, Map<String, Long> facilityHIEPatients) {
        for (FacilityRankingDto f : facilities) {
            f.setPatientsFromHIE(facilityHIEPatients.getOrDefault(f.getFacilityId(), 0L));
        }
    }
}
