package org.openphc.cce.insights.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.InboundEventRepository;
import org.openphc.cce.insights.web.dto.*;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class EventVolumeService {

    private final MatcherEventLogRepository matcherEventLogRepository;
    private final InboundEventRepository inboundEventRepository;
    private final ObjectMapper objectMapper;

    @Cacheable(value = "metrics",
            key = "'vol-summary-' + #facilityId + '-' + #source + '-' + #startDate + '-' + #endDate")
    public EventVolumeSummaryDto getSummary(String facilityId, String source,
                                            OffsetDateTime startDate, OffsetDateTime endDate) {
        List<Object[]> byFacility = matcherEventLogRepository.countByFacility(facilityId, source, null, startDate, endDate);
        // Source counts from inbound_event — captures ALL received events, not just compliance-matched
        List<Object[]> bySource = inboundEventRepository.countBySource(facilityId, startDate, endDate).stream()
                .filter(r -> source == null || source.isBlank() || source.equals(r[0]))
                .toList();
        List<Object[]> byProcessingStatus = matcherEventLogRepository.countResourceEventsByProcessingStatus(
                facilityId, source, startDate, endDate);
        long totalEvents = countedEvents(byProcessingStatus);
        // Same query and filters as /by-resource-type, so its counts add up to totalEvents.
        List<ResourceTypeCountDto> byResourceType = resourceTypeCounts(
                matcherEventLogRepository.countByResourceType(facilityId, source, startDate, endDate));

        List<EventVolumeSummaryDto.FacilityCount> facilityTop = new ArrayList<>();
        Map<String, Long> facilityTotals = new LinkedHashMap<>();
        for (Object[] r : byFacility) {
            String fid = (String) r[0];
            long cnt = ((Number) r[2]).longValue();
            facilityTotals.merge(fid, cnt, Long::sum);
        }
        facilityTotals.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(10)
                .forEach(e -> facilityTop.add(EventVolumeSummaryDto.FacilityCount.builder()
                        .facilityId(e.getKey())
                        .count(e.getValue())
                        .build()));

        List<EventVolumeSummaryDto.SourceCount> sourceCounts = bySource.stream()
                .map(r -> EventVolumeSummaryDto.SourceCount.builder()
                        .source((String) r[0])
                        .count(((Number) r[1]).longValue())
                        .build())
                .collect(Collectors.toList());

        // Build processing status breakdown with counts and percentages
        Map<String, EventVolumeSummaryDto.StatusCount> statusBreakdown = buildProcessingStatusBreakdown(byProcessingStatus);

        return EventVolumeSummaryDto.builder()
                .totalEvents(totalEvents)
                .processingStatusBreakdown(statusBreakdown)
                .byResourceType(byResourceType)
                .byFacility(facilityTop)
                .bySource(sourceCounts)
                .build();
    }

    /**
     * The summary's total: the events of its processing-status breakdown that are not DUPLICATE. The
     * breakdown counts only events with a FHIR resource type, so the total equals matched + zeroMatch
     * and the sum of /by-resource-type for the same filters. Duplicates stay visible in the breakdown.
     */
    private static long countedEvents(List<Object[]> byProcessingStatus) {
        return byProcessingStatus.stream()
                .filter(r -> !"DUPLICATE".equalsIgnoreCase((String) r[0]))
                .mapToLong(r -> ((Number) r[1]).longValue())
                .sum();
    }

    /** Count and percentage per processing status. The percentages are shares of all three statuses. */
    private Map<String, EventVolumeSummaryDto.StatusCount> buildProcessingStatusBreakdown(List<Object[]> rows) {
        long total = rows.stream().mapToLong(r -> ((Number) r[1]).longValue()).sum();
        EventVolumeSummaryDto.StatusCount zero = EventVolumeSummaryDto.StatusCount.builder()
                .count(0).percentage(0.0).build();
        Map<String, EventVolumeSummaryDto.StatusCount> breakdown = new LinkedHashMap<>();
        breakdown.put("matched", zero);
        breakdown.put("zeroMatch", zero);
        breakdown.put("duplicate", zero);
        for (Object[] row : rows) {
            String status = (String) row[0];
            long count = ((Number) row[1]).longValue();
            String key = mapStatusKey(status);
            breakdown.put(key, EventVolumeSummaryDto.StatusCount.builder()
                    .count(count)
                    .percentage(percentage(count, total))
                    .build());
        }
        return breakdown;
    }

    private String mapStatusKey(String dbStatus) {
        if (dbStatus == null) return "unknown";
        switch (dbStatus.toUpperCase()) {
            case "MATCHED": return "matched";
            case "ZERO_MATCH": return "zeroMatch";
            case "DUPLICATE": return "duplicate";
            default: return dbStatus.toLowerCase();
        }
    }

    @Cacheable(value = "metrics",
            key = "'vol-restype-' + #facilityId + '-' + #source + '-' + #startDate + '-' + #endDate")
    public List<ResourceTypeCountDto> getByResourceType(String facilityId, String source,
                                                        OffsetDateTime startDate, OffsetDateTime endDate) {
        return resourceTypeCounts(
                matcherEventLogRepository.countByResourceType(facilityId, source, startDate, endDate));
    }

    /** Rows of [resource_type, count] as counts with their share of the rows' total. */
    private static List<ResourceTypeCountDto> resourceTypeCounts(List<Object[]> rows) {
        long total = rows.stream().mapToLong(r -> ((Number) r[1]).longValue()).sum();
        return rows.stream()
                .map(row -> {
                    long count = ((Number) row[1]).longValue();
                    return ResourceTypeCountDto.builder()
                            .resourceType((String) row[0])
                            .count(count)
                            .percentage(percentage(count, total))
                            .build();
                })
                .collect(Collectors.toList());
    }

    /** count as a percentage of total, to one decimal place; 0 when there is nothing to divide. */
    static double percentage(long count, long total) {
        return total > 0 ? Math.round(count * 1000.0 / total) / 10.0 : 0.0;
    }

    @Cacheable(value = "metrics", key = "'vol-facility-' + #resourceType + '-' + #startDate + '-' + #endDate + '-' + (#facilityId ?: 'all')")
    public List<FacilityEventCountDto> getByFacility(String resourceType,
                                                     OffsetDateTime startDate, OffsetDateTime endDate,
                                                     String facilityId) {
        List<Object[]> rows = matcherEventLogRepository.countByFacility(facilityId, null, resourceType, startDate, endDate);
        // rows: [facility_id, resource_type, count] — aggregate by facility. Sorted by facility id, the
        // order the endpoint pages in (facility ids are unique, so the order is total).
        Map<String, List<Object[]>> grouped = new TreeMap<>();
        for (Object[] row : rows) {
            grouped.computeIfAbsent((String) row[0], k -> new ArrayList<>()).add(row);
        }
        // Name each facility as the facility ranking does (see FacilityNames).
        Map<String, String> facilityNames = FacilityNames.byId(matcherEventLogRepository);
        return grouped.entrySet().stream().map(e -> {
            List<ResourceTypeCountDto> byType = e.getValue().stream()
                    .map(r -> ResourceTypeCountDto.builder()
                            .resourceType((String) r[1])
                            .count(((Number) r[2]).longValue())
                            .build())
                    .collect(Collectors.toList());
            long total = byType.stream().mapToLong(ResourceTypeCountDto::getCount).sum();
            return FacilityEventCountDto.builder()
                    .facilityId(e.getKey())
                    .facilityName(facilityNames.getOrDefault(e.getKey(), e.getKey()))
                    .totalEvents(total)
                    .byResourceType(byType)
                    .build();
        }).collect(Collectors.toList());
    }

    @Cacheable(value = "metrics",
            key = "'vol-practitioner-' + #facilityId + '-' + #resourceType + '-' + #startDate + '-' + #endDate")
    public List<PractitionerEventCountDto> getByPractitioner(String facilityId, String resourceType,
                                                             OffsetDateTime startDate, OffsetDateTime endDate) {
        // countByPractitioner() relied on the unpopulated inbound_event_logs.practitioner_ref
        // materialized column (see PractitionerExtractor) - parse each candidate event's resource
        // body directly instead, same as PractitionerRankingService.
        List<Object[]> rows = new ArrayList<>(); // [practitioner_ref, practitioner_display, resource_type, count=1, facility_id]
        for (Object[] candidate : matcherEventLogRepository.findPractitionerCandidateEvents(
                startDate, endDate, facilityId, resourceType)) {
            String dataJson = (String) candidate[2];
            if (dataJson == null || dataJson.isEmpty()) continue;
            try {
                JsonNode root = objectMapper.readTree(dataJson);
                PractitionerExtractor.PractitionerRef found = PractitionerExtractor.extract(root);
                if (found == null) continue;
                String bodyResourceType = root.has("resourceType") ? root.get("resourceType").asString(null) : null;
                rows.add(new Object[]{found.reference(), found.display(), bodyResourceType, 1L, candidate[1]});
            } catch (Exception e) {
                log.debug("Failed to parse resource body for practitioner extraction: {}", e.getMessage());
            }
        }
        // rows: [practitioner_ref, practitioner_display, resource_type, count, facility_id]. Sorted by practitioner
        // reference, the order the endpoint pages in (references are unique, so the order is total).
        Map<String, List<Object[]>> grouped = new TreeMap<>();
        for (Object[] row : rows) {
            grouped.computeIfAbsent((String) row[0], k -> new ArrayList<>()).add(row);
        }
        // Name each facility as the facility ranking does (see FacilityNames).
        Map<String, String> facilityNames = FacilityNames.byId(matcherEventLogRepository);
        return grouped.entrySet().stream().map(e -> {
            // The practitioner's facility: the first of their events that carries one.
            String practitionerFacility = e.getValue().stream()
                    .map(r -> (String) r[4])
                    .filter(id -> id != null && !id.isBlank())
                    .findFirst()
                    .orElse(null);
            Map<String, Long> countByResourceType = new LinkedHashMap<>();
            for (Object[] r : e.getValue()) {
                countByResourceType.merge((String) r[2], ((Number) r[3]).longValue(), Long::sum);
            }
            List<ResourceTypeCountDto> byType = countByResourceType.entrySet().stream()
                    .map(rt -> ResourceTypeCountDto.builder()
                            .resourceType(rt.getKey())
                            .count(rt.getValue())
                            .build())
                    .collect(Collectors.toList());
            long total = byType.stream().mapToLong(ResourceTypeCountDto::getCount).sum();
            String display = e.getValue().get(0)[1] != null ? (String) e.getValue().get(0)[1] : null;
            return PractitionerEventCountDto.builder()
                    .practitionerRef(e.getKey())
                    .practitionerDisplay(display)
                    .facilityId(practitionerFacility)
                    .facilityName(practitionerFacility != null ? facilityNames.getOrDefault(practitionerFacility, practitionerFacility) : null)
                    .totalEvents(total)
                    .byResourceType(byType)
                    .build();
        }).collect(Collectors.toList());
    }

    @Cacheable(value = "metrics", key = "'vol-source-' + #facilityId + '-' + #startDate + '-' + #endDate")
    public List<SourceSystemCountDto> getBySource(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate) {
        // Source counts from inbound_event — shows ALL events received per source with status breakdown
        List<Object[]> rows = inboundEventRepository.countEventsBySourceAndStatus(facilityId, startDate, endDate);
        // rows: [source, status, count]
        Map<String, Map<String, Long>> grouped = new LinkedHashMap<>();
        for (Object[] row : rows) {
            String source = (String) row[0];
            String status = (String) row[1];
            long count = ((Number) row[2]).longValue();
            grouped.computeIfAbsent(source, k -> new LinkedHashMap<>()).put(status, count);
        }
        return grouped.entrySet().stream().map(e -> {
            Map<String, Long> statusCounts = e.getValue();
            long total = statusCounts.values().stream().mapToLong(Long::longValue).sum();
            // Map status counts as ResourceTypeCountDto (reusing DTO — status acts as category)
            List<ResourceTypeCountDto> byStatus = statusCounts.entrySet().stream()
                    .map(s -> ResourceTypeCountDto.builder()
                            .resourceType(s.getKey())
                            .count(s.getValue())
                            .build())
                    .collect(Collectors.toList());
            return SourceSystemCountDto.builder()
                    .source(e.getKey())
                    .totalEvents(total)
                    .byResourceType(byStatus)
                    .build();
        }).collect(Collectors.toList());
    }

    @Cacheable(value = "metrics", key = "'vol-trends-' + #interval + '-' + #facilityId + '-' + #source + '-'"
            + " + #resourceType + '-' + #startDate + '-' + #endDate")
    public EventVolumeTrendDto getTrends(String interval, OffsetDateTime startDate, OffsetDateTime endDate,
                                          String facilityId, String source, String resourceType) {
        String dbInterval = DateUtil.mapInterval(interval);
        // When filtering by source, use inbound_event to capture ALL received events (not just compliance-matched)
        List<Object[]> rows = (source != null && !source.isBlank())
                ? inboundEventRepository.findEventTrends(dbInterval, facilityId, source, resourceType, startDate, endDate)
                : matcherEventLogRepository.findEventTrends(dbInterval, facilityId, source, resourceType, startDate, endDate);

        // rows: [period, resource_type, count] — aggregate by period
        Map<String, Map<String, Long>> periodMap = new LinkedHashMap<>();
        for (Object[] row : rows) {
            // An event without a clinical time (event_time is Nullable) has no period to plot; without
            // a date filter it is not excluded by the query, and extractDate(null) threw (a 500).
            if (row[0] == null) continue;
            String period = DateUtil.extractDate(row[0]);
            String rowResourceType = (String) row[1];
            long count = ((Number) row[2]).longValue();
            periodMap.computeIfAbsent(period, k -> new LinkedHashMap<>()).put(rowResourceType, count);
        }

        List<EventVolumeTrendDto.TrendPoint> trends = periodMap.entrySet().stream().map(e -> {
            long total = e.getValue().values().stream().mapToLong(Long::longValue).sum();
            return EventVolumeTrendDto.TrendPoint.builder()
                    .period(e.getKey())
                    .total(total)
                    .byResourceType(e.getValue())
                    .build();
        }).collect(Collectors.toList());

        return EventVolumeTrendDto.builder()
                .interval(interval != null ? interval : "weekly")
                .trends(trends)
                .build();
    }

    public SourceComparisonDto compareSourceSystems(String sourceA, String sourceB,
                                                     long windowSeconds, String facilityId,
                                                     OffsetDateTime startDate, OffsetDateTime endDate,
                                                     int sampleLimit) {
        // Source comparison uses inbound_event — captures ALL events received, not just compliance-matched
        List<Object[]> overlapRows = inboundEventRepository.findOverlappingEvents(
                sourceA, sourceB, windowSeconds, facilityId, startDate, endDate);

        // Unique to sourceA
        List<Object[]> uniqueARows = inboundEventRepository.findUniqueToSource(
                sourceA, sourceB, windowSeconds, facilityId, startDate, endDate);

        // Unique to sourceB
        List<Object[]> uniqueBRows = inboundEventRepository.findUniqueToSource(
                sourceB, sourceA, windowSeconds, facilityId, startDate, endDate);

        // Sample overlapping events for drill-down
        List<Object[]> sampleRows = inboundEventRepository.findOverlappingEventSamples(
                sourceA, sourceB, windowSeconds, facilityId, startDate, endDate, sampleLimit);

        long overlapCount = overlapRows.stream().mapToLong(r -> ((Number) r[1]).longValue()).sum();
        long uniqueACount = uniqueARows.stream().mapToLong(r -> ((Number) r[1]).longValue()).sum();
        long uniqueBCount = uniqueBRows.stream().mapToLong(r -> ((Number) r[1]).longValue()).sum();
        long totalA = overlapCount + uniqueACount;
        long totalB = overlapCount + uniqueBCount;

        double overlapPctA = totalA > 0 ? Math.round((double) overlapCount / totalA * 1000.0) / 10.0 : 0;
        double overlapPctB = totalB > 0 ? Math.round((double) overlapCount / totalB * 1000.0) / 10.0 : 0;

        List<SourceComparisonDto.OverlapSample> samples = sampleRows.stream().map(row -> {
            OffsetDateTime tsA = DateUtil.toOffsetDateTime(row[4]);
            OffsetDateTime tsB = DateUtil.toOffsetDateTime(row[5]);
            return SourceComparisonDto.OverlapSample.builder()
                    .eventAId((UUID) row[0])
                    .eventBId((UUID) row[1])
                    .subject((String) row[2])
                    .resourceType((String) row[3])
                    .eventTimeA(tsA)
                    .eventTimeB(tsB)
                    .timeDiffSeconds(((Number) row[6]).doubleValue())
                    .build();
        }).collect(Collectors.toList());

        return SourceComparisonDto.builder()
                .sourceA(sourceA)
                .sourceB(sourceB)
                .matchWindowSeconds(windowSeconds)
                .sourceASummary(SourceComparisonDto.SourceSummary.builder()
                        .source(sourceA)
                        .totalEvents(totalA)
                        .uniqueEvents(uniqueACount)
                        .overlappingEvents(overlapCount)
                        .overlapPercentage(overlapPctA)
                        .uniqueByResourceType(toResourceTypeCounts(uniqueARows))
                        .build())
                .sourceBSummary(SourceComparisonDto.SourceBSummary.builder()
                        .source(sourceB)
                        .totalEvents(totalB)
                        .uniqueEvents(uniqueBCount)
                        .overlappingEvents(overlapCount)
                        .overlapPercentage(overlapPctB)
                        .uniqueByResourceType(toResourceTypeCounts(uniqueBRows))
                        .build())
                .overlap(SourceComparisonDto.OverlapSummary.builder()
                        .totalOverlappingEvents(overlapCount)
                        .byResourceType(toResourceTypeCounts(overlapRows))
                        .build())
                .samples(samples)
                .build();
    }

    private List<SourceComparisonDto.ResourceTypeCount> toResourceTypeCounts(List<Object[]> rows) {
        return rows.stream()
                .map(r -> SourceComparisonDto.ResourceTypeCount.builder()
                        .resourceType((String) r[0])
                        .count(((Number) r[1]).longValue())
                        .build())
                .collect(Collectors.toList());
    }
}
