package org.openphc.cce.insights.service;

import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.domain.repository.DeviationRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.ProtocolInstanceRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.openphc.cce.insights.web.dto.FacilityRankingDto;
import org.springframework.stereotype.Service;
import org.springframework.cache.annotation.Cacheable;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FacilityRankingService {

    private final MatcherEventLogRepository matcherEventLogRepository;
    private final DeviationRepository deviationRepository;
    private final StepInstanceRepository stepInstanceRepository;
    private final ProtocolInstanceRepository protocolInstanceRepository;

    /** The sortBy that orders facilities by name, A to Z ("asc") or Z to A ("desc"). */
    public static final String FACILITY_NAME = "facilityName";
    /** Names compared case-blind, trimmed; a facility without one sorts last. */
    private static final Comparator<String> NAME_ORDER = Comparator.nullsLast(
            Comparator.comparing(String::trim, String.CASE_INSENSITIVE_ORDER));

    /** The first {@code limit} facilities of {@link #getFullRanking}, as the dashboard's top and bottom lists use them. */
    @Cacheable(value = "analytics", key = "'rankings-' + #sortBy + '-' + #order + '-' + #limit + '-' + #startDate + '-' + #endDate + '-' + (#protocolDefinitionId ?: 'all')")
    public List<FacilityRankingDto> getRankings(OffsetDateTime startDate, OffsetDateTime endDate,
                                                 String sortBy, String order, int limit,
                                                 java.util.UUID protocolDefinitionId) {
        List<FacilityRankingDto> ranked = rank(startDate, endDate, sortBy, order, protocolDefinitionId);
        return new ArrayList<>(ranked.subList(0, Math.min(Math.max(limit, 0), ranked.size())));
    }

    /**
     * Every known facility, ranked: the active ones by the requested measure, then the inactive
     * ones, unranked, by name. Ranked by compliance, an active facility with no steps has no score
     * and follows the scored ones, unranked. The facility ranking endpoint pages and searches this
     * list, so a facility keeps its rank whatever page or search it is shown on.
     *
     * <p>A facility's patients, steps and deviations are those of the enrolments, within the
     * range, of the patients seen at its facility ID: the same enrolments its compliance page
     * counts. A patient seen at two facility IDs counts at both. Its events are the events that
     * carried its facility ID.
     */
    @Cacheable(value = "analytics", key = "'rankings-full-' + #sortBy + '-' + #order + '-' + #startDate + '-' + #endDate + '-' + (#protocolDefinitionId ?: 'all')")
    public List<FacilityRankingDto> getFullRanking(OffsetDateTime startDate, OffsetDateTime endDate,
                                                   String sortBy, String order,
                                                   java.util.UUID protocolDefinitionId) {
        return rank(startDate, endDate, sortBy, order, protocolDefinitionId);
    }

    private List<FacilityRankingDto> rank(OffsetDateTime startDate, OffsetDateTime endDate,
                                          String sortBy, String order, java.util.UUID protocolDefinitionId) {
        List<Object[]> facilityEvents = matcherEventLogRepository.findFacilityEventCounts(
                protocolDefinitionId, startDate, endDate);

        // Build facility name lookup
        Map<String, String> facilityNameMap = new LinkedHashMap<>();
        for (Object[] row : matcherEventLogRepository.findFacilityNames()) {
            facilityNameMap.put((String) row[0], (String) row[1]);
        }

        Map<String, Long> eventCountMap = new LinkedHashMap<>();
        Map<String, Long> enrolmentCountMap = new LinkedHashMap<>();

        for (Object[] row : facilityEvents) {
            String facilityId = (String) row[0];
            eventCountMap.put(facilityId, ((Number) row[2]).longValue());
        }

        for (Object[] row : protocolInstanceRepository.countEnrolmentsByFacility(
                protocolDefinitionId, startDate, endDate)) {
            enrolmentCountMap.put((String) row[0], ((Number) row[1]).longValue());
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
        // events without a facility-table row is listed too, so nothing that has data drops off,
        // even when it has none in this protocol or range (it is then inactive, as a registered
        // facility would be, and a Facility filter on it still finds its row).
        Map<String, String> registeredNameMap = new LinkedHashMap<>();
        Map<String, String> registeredDistrictMap = new LinkedHashMap<>();
        for (Object[] row : matcherEventLogRepository.findRegisteredFacilities()) {
            String facilityId = (String) row[0];
            registeredNameMap.put(facilityId, blankToNull((String) row[1]));
            registeredDistrictMap.put(facilityId, blankToNull((String) row[2]));
        }

        // Which names more than one facility carries, over every known facility (see FacilityNames)
        Set<String> sharedNames = FacilityNames.sharedNames(FacilityNames.byId(matcherEventLogRepository));

        Set<String> allFacilities = new LinkedHashSet<>();
        allFacilities.addAll(registeredNameMap.keySet());
        allFacilities.addAll(matcherEventLogRepository.findDistinctFacilityIds());
        allFacilities.addAll(eventCountMap.keySet());
        allFacilities.addAll(totalStepsMap.keySet());

        List<FacilityRankingDto> rankings = allFacilities.stream().map(facilityId -> {
            long events = eventCountMap.getOrDefault(facilityId, 0L);
            long enrolments = enrolmentCountMap.getOrDefault(facilityId, 0L);
            long deviations = deviationCountMap.getOrDefault(facilityId, 0L);
            long totalSteps = totalStepsMap.getOrDefault(facilityId, 0L);
            long completedSteps = completedStepsMap.getOrDefault(facilityId, 0L);
            long outbound = outboundEventsMap.getOrDefault(facilityId, 0L);
            long inbound = inboundEventsMap.getOrDefault(facilityId, 0L);
            boolean active = eventCountMap.containsKey(facilityId) || totalStepsMap.containsKey(facilityId);
            // Step completion: completed steps / steps. No steps, no score — not 100%.
            Double complianceRate = totalSteps > 0
                    ? Math.round((double) completedSteps / totalSteps * 1000.0) / 10.0
                    : null;
            String facilityName = registeredNameMap.get(facilityId) != null
                    ? registeredNameMap.get(facilityId)
                    : facilityNameMap.getOrDefault(facilityId, facilityId);

            return FacilityRankingDto.builder()
                    .facilityId(facilityId)
                    .facilityName(facilityName)
                    .districtName(registeredDistrictMap.get(facilityId))
                    .nameShared(FacilityNames.isShared(sharedNames, facilityName))
                    .active(active)
                    .totalEvents(events)
                    .outboundEvents(outbound)
                    .inboundEvents(inbound)
                    .totalEnrollments(enrolments)
                    .activeDeviations(deviations)
                    .complianceRate(complianceRate)
                    .build();
        }).collect(Collectors.toList());

        // Sorted by name, every facility keeps its compliance rank: rank them by compliance, best
        // first, then put the whole list, inactive facilities too, in name order.
        boolean byFacilityName = FACILITY_NAME.equals(sortBy);
        if (byFacilityName) {
            sortBy = "complianceRate";
        }

        // Active facilities are ranked by the requested measure; inactive ones have nothing to
        // rank on, so they follow, unranked, in name order. Ranked by compliance, so do the active
        // ones with no score.
        boolean byCompliance = switch (sortBy != null ? sortBy : "complianceRate") {
            case "deviationCount" -> false;
            default -> true;
        };
        Comparator<FacilityRankingDto> activeComparator = switch (sortBy != null ? sortBy : "complianceRate") {
            case "deviationCount" -> Comparator.comparingLong(FacilityRankingDto::getActiveDeviations);
            default -> Comparator.comparingDouble(FacilityRankingDto::getComplianceRate);
        };
        if (byFacilityName || "desc".equalsIgnoreCase(order)) {
            activeComparator = activeComparator.reversed();
        }
        // Ties go by facility ID, so the order, and with it every page, is the same each time
        activeComparator = activeComparator.thenComparing(FacilityRankingDto::getFacilityId);
        Comparator<FacilityRankingDto> byName = Comparator
                .comparing(FacilityRankingDto::getFacilityName, NAME_ORDER)
                .thenComparing(FacilityRankingDto::getFacilityId);
        Predicate<FacilityRankingDto> rankable =
                facility -> facility.isActive() && (!byCompliance || facility.getComplianceRate() != null);
        List<FacilityRankingDto> rankedFacilities = rankings.stream()
                .filter(rankable)
                .sorted(activeComparator)
                .toList();
        List<FacilityRankingDto> unrankedFacilities = rankings.stream()
                .filter(rankable.negate())
                .sorted(Comparator.comparing((FacilityRankingDto facility) -> !facility.isActive()).thenComparing(byName))
                .toList();

        int rank = 1;
        List<FacilityRankingDto> ranked = new ArrayList<>();
        for (FacilityRankingDto dto : rankedFacilities) {
            dto.setRank(rank++);
            ranked.add(dto);
        }
        ranked.addAll(unrankedFacilities);
        if (byFacilityName) {
            // Same names sit together, ordered by facility ID either way
            Comparator<FacilityRankingDto> names = Comparator.comparing(FacilityRankingDto::getFacilityName, NAME_ORDER);
            if ("desc".equalsIgnoreCase(order)) {
                names = names.reversed();
            }
            ranked.sort(names.thenComparing(FacilityRankingDto::getFacilityId));
        }
        return ranked;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
