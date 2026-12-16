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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PatientRiskService {

    private final DeviationRepository deviationRepository;
    private final StepInstanceRepository stepInstanceRepository;
    private final MatcherEventLogRepository matcherEventLogRepository;

    @Cacheable(value = "analytics", key = "'risk-hotspots-' + #startDate + '-' + #endDate")
    public List<AtRiskHotspotDto> getAtRiskHotspots(OffsetDateTime startDate, OffsetDateTime endDate) {
        // Name each facility as the facility ranking does: the facility table first, then the
        // name carried on its events, and the ID only when neither has one.
        Map<String, String> facilityNameMap = new LinkedHashMap<>();
        for (Object[] row : matcherEventLogRepository.findFacilityNames()) {
            facilityNameMap.put((String) row[0], (String) row[1]);
        }
        for (Object[] row : matcherEventLogRepository.findRegisteredFacilities()) {
            String registeredName = (String) row[1];
            if (registeredName != null && !registeredName.isBlank()) {
                facilityNameMap.put((String) row[0], registeredName);
            }
        }

        // Per-facility patient risk counts, aggregated entirely in ClickHouse (see
        // StepInstanceRepository#findAtRiskHotspotCounts for why this replaced a Java-side join).
        return stepInstanceRepository.findAtRiskHotspotCounts(startDate, endDate).stream().map(row -> {
            String facilityId = (String) row[0];
            long nonCompliant = ((Number) row[1]).longValue();
            long atRisk = ((Number) row[2]).longValue();
            long onTrack = ((Number) row[3]).longValue();
            long totalPatients = onTrack + atRisk + nonCompliant;

            return AtRiskHotspotDto.builder()
                    .facilityId(facilityId)
                    .facilityName(facilityNameMap.getOrDefault(facilityId, facilityId))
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
        }).collect(Collectors.toList());
    }

    @Cacheable(value = "analytics", key = "'repeat-deviations-' + #minDeviations + '-' + #startDate + '-' + #endDate")
    public List<RepeatDeviationPatientDto> getRepeatDeviationPatients(int minDeviations,
                                                                       OffsetDateTime startDate,
                                                                       OffsetDateTime endDate) {
        List<Object[]> rows = deviationRepository.findRepeatDeviationPatients(
                minDeviations, null, startDate, endDate);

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
