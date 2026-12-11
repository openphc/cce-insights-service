package org.openphc.cce.insights.service;

import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.domain.repository.DeviationRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.openphc.cce.insights.web.dto.FacilityRankingDto;
import org.springframework.stereotype.Service;
import org.springframework.cache.annotation.Cacheable;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FacilityRankingService {

    private final MatcherEventLogRepository matcherEventLogRepository;
    private final DeviationRepository deviationRepository;
    private final StepInstanceRepository stepInstanceRepository;

    @Cacheable(value = "analytics", key = "'rankings-' + #sortBy + '-' + #order + '-' + #limit + '-' + #startDate + '-' + #endDate + '-' + (#protocolDefinitionId ?: 'all')")
    public List<FacilityRankingDto> getRankings(OffsetDateTime startDate, OffsetDateTime endDate,
                                                 String sortBy, String order, int limit,
                                                 java.util.UUID protocolDefinitionId) {
        List<Object[]> facilityEvents = matcherEventLogRepository.findFacilityEventCounts(
                protocolDefinitionId, startDate, endDate);

        // Build facility name lookup
        Map<String, String> facilityNameMap = new LinkedHashMap<>();
        for (Object[] row : matcherEventLogRepository.findFacilityNames()) {
            facilityNameMap.put((String) row[0], (String) row[1]);
        }

        Map<String, Long> eventCountMap = new LinkedHashMap<>();
        Map<String, Long> activePatientMap = new LinkedHashMap<>();

        for (Object[] row : facilityEvents) {
            String facilityId = (String) row[0];
            eventCountMap.put(facilityId, ((Number) row[2]).longValue());
        }

        List<Object[]> activePatients = matcherEventLogRepository.findActivePatientsByFacility(
                protocolDefinitionId, startDate, endDate);
        for (Object[] row : activePatients) {
            activePatientMap.put((String) row[0], ((Number) row[1]).longValue());
        }

        List<Object[]> deviationRows = deviationRepository.countDeviationsByFacility(
                protocolDefinitionId, startDate, endDate);
        Map<String, Long> deviationCountMap = new LinkedHashMap<>();
        for (Object[] row : deviationRows) {
            deviationCountMap.put((String) row[0], ((Number) row[1]).longValue());
        }

        // Step-based compliance: completed+skipped / total steps per facility
        List<Object[]> stepComplianceRows = stepInstanceRepository.findStepComplianceByFacility(
                protocolDefinitionId, startDate, endDate);
        Map<String, Long> totalStepsMap = new LinkedHashMap<>();
        Map<String, Long> completedStepsMap = new LinkedHashMap<>();
        for (Object[] row : stepComplianceRows) {
            String facilityId = (String) row[0];
            totalStepsMap.put(facilityId, ((Number) row[1]).longValue());
            completedStepsMap.put(facilityId, ((Number) row[2]).longValue());
        }

        // Referral event counts per facility (outbound = initiated, inbound = closure)
        List<Object[]> referralRows = stepInstanceRepository.findReferralEventCountsByFacility(
                protocolDefinitionId, startDate, endDate);
        Map<String, Long> outboundEventsMap = new LinkedHashMap<>();
        Map<String, Long> inboundEventsMap = new LinkedHashMap<>();
        for (Object[] row : referralRows) {
            String facilityId = (String) row[0];
            outboundEventsMap.put(facilityId, ((Number) row[1]).longValue());
            inboundEventsMap.put(facilityId, ((Number) row[2]).longValue());
        }

        // Every facility in the facility table is listed, active or not; a facility that sends
        // events without a facility-table row is listed too, so nothing that has data drops off.
        Map<String, String> registeredNameMap = new LinkedHashMap<>();
        Map<String, String> registeredDistrictMap = new LinkedHashMap<>();
        for (Object[] row : matcherEventLogRepository.findRegisteredFacilities()) {
            String facilityId = (String) row[0];
            registeredNameMap.put(facilityId, blankToNull((String) row[1]));
            registeredDistrictMap.put(facilityId, blankToNull((String) row[2]));
        }

        Set<String> allFacilities = new LinkedHashSet<>();
        allFacilities.addAll(registeredNameMap.keySet());
        allFacilities.addAll(eventCountMap.keySet());
        allFacilities.addAll(totalStepsMap.keySet());

        List<FacilityRankingDto> rankings = allFacilities.stream().map(facilityId -> {
            long events = eventCountMap.getOrDefault(facilityId, 0L);
            long patients = activePatientMap.getOrDefault(facilityId, 0L);
            long deviations = deviationCountMap.getOrDefault(facilityId, 0L);
            long totalSteps = totalStepsMap.getOrDefault(facilityId, 0L);
            long completedSteps = completedStepsMap.getOrDefault(facilityId, 0L);
            long outbound = outboundEventsMap.getOrDefault(facilityId, 0L);
            long inbound = inboundEventsMap.getOrDefault(facilityId, 0L);
            boolean active = eventCountMap.containsKey(facilityId) || totalStepsMap.containsKey(facilityId);
            Double complianceRate = !active ? null
                    : totalSteps > 0
                    ? Math.round((double) completedSteps / totalSteps * 1000.0) / 10.0
                    : 100.0;
            String facilityName = registeredNameMap.get(facilityId) != null
                    ? registeredNameMap.get(facilityId)
                    : facilityNameMap.getOrDefault(facilityId, facilityId);

            return FacilityRankingDto.builder()
                    .facilityId(facilityId)
                    .facilityName(facilityName)
                    .districtName(registeredDistrictMap.get(facilityId))
                    .active(active)
                    .totalEvents(events)
                    .outboundEvents(outbound)
                    .inboundEvents(inbound)
                    .totalEnrollments(patients)
                    .activeDeviations(deviations)
                    .complianceRate(complianceRate)
                    .build();
        }).collect(Collectors.toList());

        // Active facilities are ranked by the requested measure; inactive ones have nothing to
        // rank on, so they follow, unranked, in name order.
        Comparator<FacilityRankingDto> activeComparator = switch (sortBy != null ? sortBy : "complianceRate") {
            case "deviationCount" -> Comparator.comparingLong(FacilityRankingDto::getActiveDeviations);
            case "eventVolume", "totalEvents" -> Comparator.comparingLong(FacilityRankingDto::getTotalEvents);
            default -> Comparator.comparingDouble(FacilityRankingDto::getComplianceRate);
        };
        if ("desc".equalsIgnoreCase(order)) {
            activeComparator = activeComparator.reversed();
        }
        List<FacilityRankingDto> activeFacilities = rankings.stream()
                .filter(FacilityRankingDto::isActive)
                .sorted(activeComparator)
                .toList();
        List<FacilityRankingDto> inactiveFacilities = rankings.stream()
                .filter(facility -> !facility.isActive())
                .sorted(Comparator.comparing(FacilityRankingDto::getFacilityName, String.CASE_INSENSITIVE_ORDER))
                .toList();

        int rank = 1;
        List<FacilityRankingDto> ranked = new ArrayList<>();
        for (FacilityRankingDto dto : activeFacilities) {
            if (ranked.size() >= limit) break;
            dto.setRank(rank++);
            ranked.add(dto);
        }
        for (FacilityRankingDto dto : inactiveFacilities) {
            if (ranked.size() >= limit) break;
            ranked.add(dto);
        }
        return ranked;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
