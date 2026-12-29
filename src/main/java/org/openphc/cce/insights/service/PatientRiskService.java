package org.openphc.cce.insights.service;

import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.domain.repository.DeviationRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.openphc.cce.insights.web.dto.AtRiskHotspotDto;
import org.openphc.cce.insights.web.dto.RepeatDeviationPatientDto;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PatientRiskService {

    private final DeviationRepository deviationRepository;
    private final StepInstanceRepository stepInstanceRepository;
    private final MatcherEventLogRepository matcherEventLogRepository;

    @Cacheable(value = "analytics", key = "'risk-hotspots-' + (#protocolDefinitionId ?: 'all') + '-' + #startDate + '-' + #endDate")
    public List<AtRiskHotspotDto> getAtRiskHotspots(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate) {
        // Name each facility as the facility ranking does (see FacilityNames).
        Map<String, String> facilityNameMap = FacilityNames.byId(matcherEventLogRepository);
        // And give its county as the ranking does: the facility table's district, blank meaning none.
        Map<String, String> districtMap = new HashMap<>();
        for (Object[] row : matcherEventLogRepository.findRegisteredFacilities()) {
            String district = (String) row[2];
            if (district != null && !district.isBlank()) {
                districtMap.put((String) row[0], district);
            }
        }

        // Which names more than one facility carries, over every known facility (see FacilityNames)
        Set<String> sharedNames = FacilityNames.sharedNames(facilityNameMap);

        // Per-facility patient risk counts, aggregated entirely in ClickHouse (see
        // StepInstanceRepository#findAtRiskHotspotCounts for why this replaced a Java-side join).
        return stepInstanceRepository.findAtRiskHotspotCounts(protocolDefinitionId, startDate, endDate).stream().map(row -> {
            String facilityId = (String) row[0];
            long nonCompliant = ((Number) row[1]).longValue();
            long atRisk = ((Number) row[2]).longValue();
            long onTrack = ((Number) row[3]).longValue();
            long totalPatients = onTrack + atRisk + nonCompliant;

            return AtRiskHotspotDto.builder()
                    .facilityId(facilityId)
                    .facilityName(facilityNameMap.getOrDefault(facilityId, facilityId))
                    .districtName(districtMap.get(facilityId))
                    .nameShared(FacilityNames.isShared(sharedNames, facilityNameMap.getOrDefault(facilityId, facilityId)))
                    .totalPatients(totalPatients)
                    .onTrack(AtRiskHotspotDto.CategoryCount.builder()
                            .count(onTrack)
                            .percentage(totalPatients > 0 ? Math.round((double) onTrack / totalPatients * 1000.0) / 10.0 : 0)
                            .build())
                    .atRisk(AtRiskHotspotDto.CategoryCount.builder()
                            .count(atRisk)
                            .percentage(totalPatients > 0 ? Math.round((double) atRisk / totalPatients * 1000.0) / 10.0 : 0)
                            .build())
                    .nonCompliant(AtRiskHotspotDto.CategoryCount.builder()
                            .count(nonCompliant)
                            .percentage(totalPatients > 0 ? Math.round((double) nonCompliant / totalPatients * 1000.0) / 10.0 : 0)
                            .build())
                    .build();
        })
        // Hotspots first: the most non-compliant patients (at risk or non-compliant, the count the
        // page shows), then the lowest compliance, then by ID, so the order and every page are stable
        .sorted(Comparator.comparingLong(PatientRiskService::nonCompliantPatients).reversed()
                .thenComparingDouble(h -> h.getOnTrack().getPercentage())
                .thenComparing(AtRiskHotspotDto::getFacilityId))
        .collect(Collectors.toList());
    }

    /** A hotspot's patients who are not on track: at risk or non-compliant. */
    private static long nonCompliantPatients(AtRiskHotspotDto hotspot) {
        return hotspot.getAtRisk().getCount() + hotspot.getNonCompliant().getCount();
    }

    @Cacheable(value = "analytics", key = "'repeat-deviations-' + #minDeviations + '-' + #startDate + '-' + #endDate + '-' + (#facilityId ?: 'all')")
    public List<RepeatDeviationPatientDto> getRepeatDeviationPatients(int minDeviations,
                                                                       OffsetDateTime startDate,
                                                                       OffsetDateTime endDate,
                                                                       String facilityId) {
        List<Object[]> rows = deviationRepository.findRepeatDeviationPatients(
                minDeviations, facilityId, startDate, endDate);

        return rows.stream().map(row -> RepeatDeviationPatientDto.builder()
                .patientId((String) row[0])
                .totalDeviations(((Number) row[1]).longValue())
                .overdueCount(((Number) row[2]).longValue())
                .missedCount(((Number) row[3]).longValue())
                .orderViolationCount(((Number) row[4]).longValue())
                .affectedProtocols(((Number) row[5]).longValue())
                .affectedSteps(((Number) row[6]).longValue())
                .build()
        ).collect(Collectors.toList());
    }
}
