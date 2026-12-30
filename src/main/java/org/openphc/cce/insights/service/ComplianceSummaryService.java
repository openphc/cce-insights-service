package org.openphc.cce.insights.service;

import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.domain.entity.ProtocolDefinition;
import org.openphc.cce.insights.domain.entity.ProtocolInstance;
import org.openphc.cce.insights.domain.entity.StepInstance;
import org.openphc.cce.insights.domain.enums.SlaStatus;
import org.openphc.cce.insights.domain.repository.*;
import org.openphc.cce.insights.web.dto.ComplianceSummaryDto;
import org.openphc.cce.insights.web.dto.FacilitySummaryDto;
import org.openphc.cce.insights.web.dto.PatientComplianceDto;
import org.springframework.stereotype.Service;
import org.springframework.cache.annotation.Cacheable;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ComplianceSummaryService {

    private final ProtocolDefinitionRepository protocolDefinitionRepository;
    private final ProtocolInstanceRepository protocolInstanceRepository;
    private final StepInstanceRepository stepInstanceRepository;
    private final DeviationRepository deviationRepository;
    private final MatcherEventLogRepository matcherEventLogRepository;

    /**
     * Compliance across every protocol for the patients enrolled within [startDate, endDate]
     * ({@code enrolled_at}, the clinical time of the enrolling event); a null bound is open.
     */
    @Cacheable(value = "analytics",
            key = "'compliance-all-' + (#facilityId ?: 'all') + '-' + #startDate + '-' + #endDate")
    public ComplianceSummaryDto getAllProtocolsComplianceSummary(String facilityId,
                                                                 OffsetDateTime startDate,
                                                                 OffsetDateTime endDate) {
        boolean hasFacility = facilityId != null && !facilityId.isEmpty();
        Object[] sm = hasFacility
                ? stepInstanceRepository.aggregateStepMetricsByFacility(facilityId, startDate, endDate)
                : stepInstanceRepository.aggregateStepMetricsAll(startDate, endDate);
        Object[] dm = hasFacility
                ? deviationRepository.aggregateDeviationMetricsByFacility(facilityId, startDate, endDate)
                : deviationRepository.aggregateDeviationMetricsAll(startDate, endDate);

        long totalEnrollments = toLong(sm[9]);
        if (totalEnrollments == 0) {
            return ComplianceSummaryDto.builder()
                    .totalEnrollments(0).compliantPatients(0).complianceRate(0.0)
                    .stepMetrics(ComplianceSummaryDto.StepMetrics.builder().build())
                    .deviationCount(0).deviationBreakdown(Map.of())
                    .build();
        }

        long compliantPatients = toLong(dm[0]);
        double complianceRate  = (double) compliantPatients / totalEnrollments;

        return ComplianceSummaryDto.builder()
                .totalEnrollments(totalEnrollments)
                .compliantPatients(compliantPatients)
                .complianceRate(Math.round(complianceRate * 100.0) / 100.0)
                .stepMetrics(ComplianceSummaryDto.StepMetrics.builder()
                        .totalSteps(toLong(sm[8])).completed(toLong(sm[0])).notStarted(toLong(sm[1]))
                        .slaMet(toLong(sm[2])).overdue(toLong(sm[3])).missed(toLong(sm[4])).slaUnjudged(toLong(sm[5]))
                        .completedOnTime(toLong(sm[6])).completedLate(toLong(sm[7]))
                        .optionalRecorded(sm.length > 10 ? toLong(sm[10]) : 0L)
                        .build())
                .deviationCount(toLong(dm[1]))
                .deviationBreakdown(Map.of(
                        "overdue",        toLong(dm[2]),
                        "missed",         toLong(dm[3]),
                        "orderViolation", toLong(dm[4])))
                .build();
    }

    /**
     * Compliance of one protocol for the patients enrolled within [startDate, endDate]
     * ({@code enrolled_at}, the clinical time of the enrolling event); a null bound is open.
     * Every card — patients, steps, deviations, status breakdown — is counted on that same
     * set of enrolments.
     */
    @Cacheable(value = "analytics",
            key = "'compliance-' + #protocolDefinitionId + '-' + (#facilityId ?: 'all') + '-' + #startDate + '-' + #endDate")
    public ComplianceSummaryDto getProtocolComplianceSummary(UUID protocolDefinitionId, String facilityId,
                                                             OffsetDateTime startDate, OffsetDateTime endDate) {
        ProtocolDefinition pd = protocolDefinitionRepository.findById(protocolDefinitionId)
                .orElseThrow(() -> new NotFoundException(
                        "Protocol definition not found: " + protocolDefinitionId));

        boolean hasFacility = facilityId != null && !facilityId.isEmpty();

        // Always 2 aggregate queries — no per-instance loop regardless of facility filter
        Object[] sm = hasFacility
                ? stepInstanceRepository.aggregateStepMetricsByProtocolAndFacility(protocolDefinitionId, facilityId,
                        startDate, endDate)
                : stepInstanceRepository.aggregateStepMetrics(protocolDefinitionId, startDate, endDate);
        Object[] dm = hasFacility
                ? deviationRepository.aggregateDeviationMetricsByProtocolAndFacility(protocolDefinitionId, facilityId,
                        startDate, endDate)
                : deviationRepository.aggregateDeviationMetrics(protocolDefinitionId, startDate, endDate);

        long totalEnrollments = toLong(sm[9]);
        if (totalEnrollments == 0) {
            return buildEmptySummary(pd);
        }

        // Load instances only for statusBreakdown (group by ACTIVE/COMPLETED/etc)
        List<ProtocolInstance> instances = protocolInstanceRepository.findByProtocolDefinitionId(protocolDefinitionId)
                .stream()
                .filter(pi -> isEnrolledWithin(pi, startDate, endDate)) // same enrolments as the aggregates above
                .collect(Collectors.toList());
        if (hasFacility) {
            Set<UUID> facilityInstanceIds = getFacilityInstanceIds(facilityId);
            instances = instances.stream()
                    .filter(pi -> facilityInstanceIds.contains(pi.getId()))
                    .collect(Collectors.toList());
        }
        Map<String, Long> statusBreakdown = instances.stream()
                .collect(Collectors.groupingBy(pi -> pi.getStatus().name().toLowerCase(), Collectors.counting()));

        long compliantPatients = toLong(dm[0]);
        double complianceRate  = (double) compliantPatients / totalEnrollments;

        return ComplianceSummaryDto.builder()
                .protocolDefinitionId(protocolDefinitionId)
                .protocolCanonical(pd.getUrl() + "|" + pd.getVersion())
                .totalEnrollments(totalEnrollments)
                .compliantPatients(compliantPatients)
                .statusBreakdown(statusBreakdown)
                .complianceRate(Math.round(complianceRate * 100.0) / 100.0)
                .stepMetrics(ComplianceSummaryDto.StepMetrics.builder()
                        .totalSteps(toLong(sm[8])).completed(toLong(sm[0])).notStarted(toLong(sm[1]))
                        .slaMet(toLong(sm[2])).overdue(toLong(sm[3])).missed(toLong(sm[4])).slaUnjudged(toLong(sm[5]))
                        .completedOnTime(toLong(sm[6])).completedLate(toLong(sm[7]))
                        .optionalRecorded(sm.length > 10 ? toLong(sm[10]) : 0L)
                        .build())
                .deviationCount(toLong(dm[1]))
                .deviationBreakdown(Map.of(
                        "overdue",        toLong(dm[2]),
                        "missed",         toLong(dm[3]),
                        "orderViolation", toLong(dm[4])))
                .build();
    }

    private static final Sort ENROLLED_AT_DESC = Sort.by(Sort.Direction.DESC, "enrolledAt");
    /** Enrolments read per query when the patient list is filtered by compliance category. */
    static final int STATUS_FILTER_BATCH_SIZE = 500;

    @Cacheable(value = "analytics", key = "'protocol-patients-' + #protocolDefinitionId + '-' + #statusFilter + '-' + #patientIdFilter + '-' + #startDate + '-' + #endDate + '-' + (#facilityId ?: 'all') + '-' + #limit + '-' + #offset")
    public List<PatientComplianceDto> getProtocolPatients(UUID protocolDefinitionId, String statusFilter, String patientIdFilter,
                                                          OffsetDateTime startDate, OffsetDateTime endDate,
                                                          String facilityId, int limit, int offset) {
        protocolDefinitionRepository.findById(protocolDefinitionId)
                .orElseThrow(() -> new NotFoundException(
                        "Protocol definition not found: " + protocolDefinitionId));

        boolean byStatus = statusFilter != null && !statusFilter.isEmpty();
        if (!byStatus) {
            Pageable pageable = PageRequest.of(offset / Math.max(limit, 1), limit, ENROLLED_AT_DESC);
            return toPatientRows(findCohortPage(protocolDefinitionId, patientIdFilter, startDate, endDate, facilityId, pageable));
        }

        // The category is computed, not stored, so it cannot be filtered in the query. Walk the
        // cohort in batches and keep the matches; offset and limit count matching patients, so a
        // page is only short when no more patients match.
        List<PatientComplianceDto> matches = new ArrayList<>();
        int needed = offset + limit;
        for (int batch = 0; matches.size() < needed; batch++) {
            List<ProtocolInstance> instances = findCohortPage(protocolDefinitionId, patientIdFilter, startDate, endDate, facilityId,
                    PageRequest.of(batch, STATUS_FILTER_BATCH_SIZE, ENROLLED_AT_DESC));
            for (PatientComplianceDto row : toPatientRows(instances)) {
                if (statusFilter.equalsIgnoreCase(row.getComplianceCategory())) matches.add(row);
            }
            if (instances.size() < STATUS_FILTER_BATCH_SIZE) break;
        }
        return matches.subList(Math.min(offset, matches.size()), Math.min(needed, matches.size()));
    }

    /**
     * Same enrolment cohort (enrolled_at in range, patients seen at a facility in the scope) as the
     * protocol compliance summary, newest first.
     */
    private List<ProtocolInstance> findCohortPage(UUID protocolDefinitionId, String patientIdFilter,
                                                  OffsetDateTime startDate, OffsetDateTime endDate,
                                                  String facilityId, Pageable pageable) {
        Page<ProtocolInstance> page = patientIdFilter != null && !patientIdFilter.isEmpty()
                ? protocolInstanceRepository.findByProtocolDefinitionIdAndPatientIdContaining(
                        protocolDefinitionId, patientIdFilter, startDate, endDate, facilityId, pageable)
                : protocolInstanceRepository.findByProtocolDefinitionId(protocolDefinitionId, startDate, endDate,
                        facilityId, pageable);
        return page.getContent();
    }

    /** One row per enrolment, with its steps and deviation count batch-loaded in 2 queries. */
    private List<PatientComplianceDto> toPatientRows(List<ProtocolInstance> instances) {
        if (instances.isEmpty()) return List.of();
        List<UUID> ids = instances.stream().map(ProtocolInstance::getId).collect(Collectors.toList());
        Map<UUID, List<StepInstance>> stepsByInstance = stepInstanceRepository
                .findByProtocolInstanceIdIn(ids)
                .stream()
                .collect(Collectors.groupingBy(StepInstance::getProtocolInstanceId));
        Map<UUID, Long> devCountByInstance = deviationRepository
                .countDeviationsByProtocolInstanceIdIn(ids)
                .stream()
                .collect(Collectors.toMap(r -> (UUID) r[0], r -> (Long) r[1]));

        List<PatientComplianceDto> results = new ArrayList<>();
        for (ProtocolInstance pi : instances) {
            List<StepInstance> steps = stepsByInstance.getOrDefault(pi.getId(), List.of());
            long completedCount = steps.stream().filter(StepInstance::isCompleted).count();
            double rate = steps.isEmpty() ? 0.0 : (double) completedCount / steps.size();
            long activeDevs = devCountByInstance.getOrDefault(pi.getId(), 0L);

            results.add(PatientComplianceDto.builder()
                    .patientId(pi.getPatientId())
                    .protocolInstanceId(pi.getId().toString())
                    .protocolCanonical(pi.getProtocolCanonical())
                    .enrolledAt(pi.getEnrolledAt())
                    .status(pi.getStatus().name().toLowerCase())
                    .complianceRate(Math.round(rate * 1000.0) / 10.0)
                    .complianceCategory(computeCategory(steps, activeDevs))
                    .stepsCompleted(completedCount)
                    .totalSteps(steps.size())
                    .activeDeviations(activeDevs)
                    .build());
        }
        return results;
    }

    /** Compliance of one facility for the patients enrolled within [startDate, endDate] (a null bound is open). */
    @Cacheable(value = "analytics", key = "'facility-' + #facilityId + '-' + #startDate + '-' + #endDate")
    public FacilitySummaryDto getFacilityComplianceSummary(String facilityId,
                                                           OffsetDateTime startDate, OffsetDateTime endDate) {
        List<Object[]> rows = matcherEventLogRepository.findPatientsByFacility(facilityId, startDate, endDate);
        Set<String> patients = new LinkedHashSet<>();
        for (Object[] row : rows) patients.add((String) row[1]);

        // 2 aggregate queries replace findAll() + N+1 per-instance loops
        List<Object[]> stepMetrics = stepInstanceRepository.findProtocolStepMetricsByFacility(facilityId, startDate, endDate);
        if (stepMetrics.isEmpty()) {
            return FacilitySummaryDto.builder()
                    .facilityId(facilityId)
                    .totalPatients(patients.size())
                    .totalEnrollments(0)
                    .overallComplianceRate(0.0)
                    .protocolBreakdown(List.of())
                    .build();
        }

        List<Object[]> deviationCounts = deviationRepository.findDeviationCountsByFacilityGroupedByProtocol(
                facilityId, startDate, endDate);
        Map<String, Long> devsByProtocol = deviationCounts.stream()
                .collect(Collectors.toMap(r -> (String) r[0], r -> (Long) r[1]));

        long totalCompleted = 0, totalSteps = 0, totalEnrollments = 0;
        List<FacilitySummaryDto.ProtocolBreakdown> breakdowns = new ArrayList<>();

        for (Object[] sm : stepMetrics) {
            String protocolDefId     = (String) sm[0];
            String protocolCanonical = (String) sm[1];
            long enrollments         = toLong(sm[2]);
            long pTotal              = toLong(sm[3]);
            long pCompleted          = toLong(sm[4]);
            long activeDevs          = devsByProtocol.getOrDefault(protocolDefId, 0L);

            totalEnrollments += enrollments;
            totalCompleted   += pCompleted;
            totalSteps       += pTotal;

            double pRate = pTotal > 0 ? Math.round((double) pCompleted / pTotal * 100.0) / 100.0 : 0;
            breakdowns.add(FacilitySummaryDto.ProtocolBreakdown.builder()
                    .protocolDefinitionId(protocolDefId)
                    .protocolCanonical(protocolCanonical)
                    .enrollments(enrollments)
                    .complianceRate(pRate)
                    .activeDeviations(activeDevs)
                    .build());
        }

        double overallRate = totalSteps > 0 ? Math.round((double) totalCompleted / totalSteps * 100.0) / 100.0 : 0;

        return FacilitySummaryDto.builder()
                .facilityId(facilityId)
                .totalPatients(patients.size())
                .totalEnrollments(totalEnrollments)
                .overallComplianceRate(overallRate)
                .protocolBreakdown(breakdowns)
                .build();
    }

    /**
     * A patient's compliance category on one protocol instance. It is {@code non_compliant} when
     * the instance has any deviation (overdue, missed or order violation), which is the rule the
     * dashboard's compliant/non-compliant tiles use, or when a step still outstanding is MISSED or
     * OVERDUE but no deviation has been recorded for it yet. Otherwise it is {@code on_track}.
     * <p>
     * Example: three steps, the first completed out of order (one ORDER_VIOLATION deviation), the
     * other two not yet due → {@code non_compliant}.
     */
    static String computeCategory(List<StepInstance> steps, long deviationCount) {
        if (deviationCount > 0) return "non_compliant";
        boolean hasMissed = steps.stream().anyMatch(s -> !s.isCompleted() && s.getSlaStatus() == SlaStatus.MISSED);
        if (hasMissed) return "non_compliant";
        boolean hasOverdue = steps.stream().anyMatch(s -> !s.isCompleted() && s.getSlaStatus() == SlaStatus.OVERDUE);
        if (hasOverdue) return "non_compliant";
        return "on_track";
    }

    private ComplianceSummaryDto buildEmptySummary(ProtocolDefinition pd) {
        return ComplianceSummaryDto.builder()
                .protocolDefinitionId(pd.getId())
                .protocolCanonical(pd.getUrl() + "|" + pd.getVersion())
                .totalEnrollments(0)
                .statusBreakdown(Map.of())
                .complianceRate(0.0)
                .stepMetrics(ComplianceSummaryDto.StepMetrics.builder().build())
                .deviationCount(0)
                .deviationBreakdown(Map.of("overdue", 0L, "missed", 0L, "orderViolation", 0L))
                .build();
    }

    private Set<UUID> getFacilityInstanceIds(String facilityId) {
        // Every enrolment at the facility: callers apply their own enrolled-within filter.
        List<Object[]> rows = matcherEventLogRepository.findPatientsByFacility(facilityId, null, null);
        Set<UUID> ids = new HashSet<>();
        for (Object[] row : rows) {
            ids.add((UUID) row[2]);
        }
        return ids;
    }

    /** Whether an enrolment's enrolled_at falls within [startDate, endDate]; a null bound is open. */
    private static boolean isEnrolledWithin(ProtocolInstance protocolInstance,
                                            OffsetDateTime startDate, OffsetDateTime endDate) {
        OffsetDateTime enrolledAt = protocolInstance.getEnrolledAt();
        if (enrolledAt == null) {
            return startDate == null && endDate == null; // undated enrolments only count with no range
        }
        return (startDate == null || !enrolledAt.isBefore(startDate))
                && (endDate == null || !enrolledAt.isAfter(endDate));
    }

    private static long toLong(Object val) {
        if (val == null) return 0L;
        if (val instanceof Long l) return l;
        if (val instanceof Number n) return n.longValue();
        return 0L;
    }
}
