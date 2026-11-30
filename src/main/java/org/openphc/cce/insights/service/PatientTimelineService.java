package org.openphc.cce.insights.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.openphc.cce.insights.domain.entity.*;
import org.openphc.cce.insights.domain.enums.SlaStatus;
import org.openphc.cce.insights.domain.repository.*;
import org.openphc.cce.insights.web.dto.PatientTimelineDto;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PatientTimelineService {

    private final ProtocolInstanceRepository protocolInstanceRepository;
    private final StepInstanceRepository stepInstanceRepository;
    private final ProtocolDefinitionRepository protocolDefinitionRepository;
    private final DeviationRepository deviationRepository;
    private final MatcherEventLogRepository matcherEventLogRepository;
    private final ObjectMapper objectMapper;

    public PatientTimelineDto getTimeline(String patientId) {
        List<ProtocolInstance> instances = protocolInstanceRepository.findByPatientId(patientId);
        List<UUID> instanceIds = instances.stream().map(ProtocolInstance::getId).collect(Collectors.toList());

        // Batch load steps and deviations in 2 queries (replaces N+1 per protocol instance)
        Map<UUID, List<StepInstance>> stepsByInstance = stepInstanceRepository
                .findByProtocolInstanceIdIn(instanceIds)
                .stream()
                .sorted(Comparator.comparing(StepInstance::getDueDate,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .collect(Collectors.groupingBy(StepInstance::getProtocolInstanceId));
        Map<UUID, List<Deviation>> deviationsByInstance = deviationRepository
                .findByProtocolInstanceIdIn(instanceIds)
                .stream()
                .collect(Collectors.groupingBy(Deviation::getProtocolInstanceId));

        List<PatientTimelineDto.ProtocolTimeline> protocols = new ArrayList<>();
        for (ProtocolInstance pi : instances) {
            List<StepInstance> steps = stepsByInstance.getOrDefault(pi.getId(), List.of());
            long completed = steps.stream().filter(StepInstance::isCompleted).count();
            double rate = steps.isEmpty() ? 0.0 : (double) completed / steps.size();

            // Resolve ordered action list and titles from protocol definition
            List<String[]> orderedActions = resolveOrderedActions(pi.getProtocolDefinitionId());
            Map<String, String> stepTitles = new LinkedHashMap<>();
            for (String[] pair : orderedActions) {
                stepTitles.put(pair[0], pair[1]);
            }

            // Build event context lookup: stepInstance.matchedEventId → EventContext (practitioner, facilityId, facilityName)
            Map<UUID, EventContext> eventContextMap = resolveEventContext(steps);

            // Deviations already loaded in batch above
            List<Deviation> deviations = deviationsByInstance.getOrDefault(pi.getId(), List.of());
            Map<String, Deviation> deviationByActionId = resolveDeviationsByActionId(deviations, steps);

            // Build Protocol Journey (one row per protocol-defined action)
            List<PatientTimelineDto.JourneyStep> journey = buildJourney(orderedActions, steps, stepTitles, eventContextMap, deviationByActionId);

            // Build Compliance Timeline events
            List<PatientTimelineDto.TimelineEvent> events = new ArrayList<>();

            events.add(PatientTimelineDto.TimelineEvent.builder()
                    .timestamp(pi.getEnrolledAt())
                    .type("enrollment")
                    .state("ENROLLED")
                    .description("Enrolled in " + pi.getProtocolCanonical())
                    .build());

            for (StepInstance si : steps) {
                String stepName = stepTitles.getOrDefault(si.getActionId(), formatActionId(si.getActionId()));
                OffsetDateTime ts = resolveTimestamp(si);
                String displayStatus = si.displayStatus();
                String type = "step_" + displayStatus.toLowerCase();

                PatientTimelineDto.TimelineEvent.TimelineEventBuilder builder =
                        PatientTimelineDto.TimelineEvent.builder()
                                .timestamp(ts)
                                .type(type)
                                .actionId(si.getActionId())
                                .stepName(stepName)
                                .state(displayStatus)
                                .stepStatus(si.getStepStatus() != null ? si.getStepStatus().name() : null)
                                .slaStatus(si.getSlaStatus() != null ? si.getSlaStatus().name() : null)
                                .effectiveDateTime(completionTime(si));

                if (si.isCompleted()) {
                    builder.source(si.getCompletedBySource());
                } else if (si.getSlaStatus() == SlaStatus.OVERDUE && si.getDueDate() != null) {
                    int daysOverdue = (int) ChronoUnit.DAYS.between(si.getDueDate(), OffsetDateTime.now());
                    builder.daysOverdue(Math.max(daysOverdue, 0));
                }

                events.add(builder.build());
            }

            events.sort(Comparator.comparing(PatientTimelineDto.TimelineEvent::getTimestamp,
                    Comparator.nullsLast(Comparator.naturalOrder())));

            protocols.add(PatientTimelineDto.ProtocolTimeline.builder()
                    .protocolInstanceId(pi.getId().toString())
                    .protocolCanonical(pi.getProtocolCanonical())
                    .status(pi.getStatus().name().toLowerCase())
                    .complianceRate(Math.round(rate * 1000.0) / 10.0)
                    .journey(journey)
                    .timeline(events)
                    .build());
        }

        return PatientTimelineDto.builder()
                .patientId(patientId)
                .protocols(protocols)
                .build();
    }

    /**
     * Build a consolidated journey: one row per protocol-defined action, in definition order.
     * Shows the latest/best status for each action.
     */
    private List<PatientTimelineDto.JourneyStep> buildJourney(
            List<String[]> orderedActions, List<StepInstance> steps,
            Map<String, String> stepTitles, Map<UUID, EventContext> eventContextMap,
            Map<String, Deviation> deviationByActionId) {

        // Group steps by actionId
        Map<String, List<StepInstance>> stepsByAction = steps.stream()
                .collect(Collectors.groupingBy(StepInstance::getActionId, LinkedHashMap::new, Collectors.toList()));

        List<PatientTimelineDto.JourneyStep> journey = new ArrayList<>();
        for (String[] action : orderedActions) {
            String actionId = action[0];
            String title = action[1];
            int depth = action.length > 2 ? Integer.parseInt(action[2]) : 0;
            String parentActionId = action.length > 3 && !action[3].isEmpty() ? action[3] : null;
            String requiredBehavior = action.length > 4 && !action[4].isEmpty() ? action[4] : null;
            List<StepInstance> actionSteps = stepsByAction.getOrDefault(actionId, List.of());

            if (actionSteps.isEmpty()) {
                // No step_instance exists for this action
                journey.add(PatientTimelineDto.JourneyStep.builder()
                        .actionId(actionId)
                        .parentActionId(parentActionId)
                        .stepName(title)
                        .status("NOT_STARTED")
                        .completionCount(0)
                        .requiredBehavior(requiredBehavior)
                        .depth(depth)
                        .build());
            } else {
                // Pick the "best" status: COMPLETED > OVERDUE > MISSED > NOT_STARTED
                StepInstance best = pickBestStep(actionSteps);
                int completedCount = (int) actionSteps.stream()
                        .filter(StepInstance::isCompleted)
                        .count();
                EventContext ctx = eventContextMap.get(best.getId());
                // For completed, prefer the first completion's context
                if (best.isCompleted() && ctx == null) {
                    ctx = actionSteps.stream()
                            .filter(StepInstance::isCompleted)
                            .map(s -> eventContextMap.get(s.getId()))
                            .filter(Objects::nonNull)
                            .findFirst()
                            .orElse(null);
                }

                journey.add(PatientTimelineDto.JourneyStep.builder()
                        .actionId(actionId)
                        .parentActionId(parentActionId)
                        .stepName(title)
                        .status(best.displayStatus())
                        .stepStatus(best.getStepStatus() != null ? best.getStepStatus().name() : null)
                        .slaStatus(best.getSlaStatus() != null ? best.getSlaStatus().name() : null)
                        .completionCount(completedCount)
                        .effectiveDateTime(completionTime(best))
                        .dueDate(best.getDueDate() != null ? best.getDueDate().toString() : null)
                        .source(best.getCompletedBySource())
                        .practitioner(ctx != null ? ctx.practitioner : null)
                        .facilityId(ctx != null ? ctx.facilityId : null)
                        .facilityName(ctx != null ? ctx.facilityName : null)
                        .requiredBehavior(requiredBehavior)
                        .depth(depth)
                        .description(resolveDeviationDescription(actionId, deviationByActionId, best))
                        .build());
            }
        }
        return journey;
    }

    /**
     * Map deviations to their corresponding actionId via stepInstanceId lookup.
     */
    private Map<String, Deviation> resolveDeviationsByActionId(List<Deviation> deviations, List<StepInstance> steps) {
        Map<UUID, String> stepIdToAction = steps.stream()
                .collect(Collectors.toMap(StepInstance::getId, StepInstance::getActionId, (a, b) -> a));
        Map<String, Deviation> result = new HashMap<>();
        for (Deviation d : deviations) {
            String actionId = stepIdToAction.get(d.getStepInstanceId());
            if (actionId != null) {
                result.putIfAbsent(actionId, d);
            }
        }
        return result;
    }

    /**
     * Resolve a human-readable description for a deviation on this action, or null if none.
     */
    private String resolveDeviationDescription(String actionId, Map<String, Deviation> deviationByActionId, StepInstance best) {
        Deviation dev = deviationByActionId.get(actionId);
        if (dev == null) return null;
        return switch (dev.getDeviationType()) {
            case OVERDUE -> best.isCompleted()
                    ? "Completed after SLA window"
                    : "Step overdue — exceeded expected timeframe";
            case MISSED -> "Step missed — no completion recorded within window";
            case ORDER_VIOLATION -> "Completed out of expected protocol order";
        };
    }

    /**
     * Pick the most representative step for a given action, by display status.
     * Priority: COMPLETED > OVERDUE > MISSED > NOT_STARTED
     */
    private StepInstance pickBestStep(List<StepInstance> steps) {
        Map<String, Integer> priority = Map.of(
                "COMPLETED", 0,
                "OVERDUE", 1,
                "MISSED", 2,
                "NOT_STARTED", 3
        );
        return steps.stream()
                .min(Comparator.comparingInt(s -> priority.getOrDefault(s.displayStatus(), 99)))
                .orElse(steps.get(0));
    }

    /**
     * Resolve event context (practitioner, facilityId, facilityName) for completed steps.
     * Uses step_instance.matched_event_id → matcher_event_logs → inbound_event_logs.
     * Returns a map of stepInstance.id → EventContext.
     */
    private Map<UUID, EventContext> resolveEventContext(List<StepInstance> steps) {
        Map<UUID, EventContext> result = new HashMap<>();
        Map<UUID, UUID> stepToEvent = new LinkedHashMap<>();
        for (StepInstance si : steps) {
            if (si.getMatchedEventId() != null) {
                stepToEvent.put(si.getId(), si.getMatchedEventId());
            }
        }
        if (stepToEvent.isEmpty()) return result;

        List<MatcherEventLog> eventLogs = matcherEventLogRepository.findByMatcherEventIds(
                stepToEvent.values().stream().distinct().collect(Collectors.toList()));
        Map<UUID, MatcherEventLog> eventMap = eventLogs.stream().collect(Collectors.toMap(MatcherEventLog::getId, e -> e));

        for (Map.Entry<UUID, UUID> entry : stepToEvent.entrySet()) {
            MatcherEventLog el = eventMap.get(entry.getValue());
            if (el != null) {
                String practitioner = el.getData() != null ? extractPractitioner(el.getData()) : null;
                String facilityId = el.getFacilityId();
                // Prefer the envelope-sourced facilityname (tibERbu and any future adaptor that
                // sets it directly) over re-deriving it from the FHIR body. Falls back to the
                // existing body-derived extraction for sources that never populate the envelope
                // attribute (e.g. ebuzima/CHW App, whose ServiceRequest.locationReference /
                // Encounter.location[] shapes extractFacilityName already recognizes) - both paths
                // stay live, neither replaces the other.
                String facilityName = el.getFacilityName();
                if (facilityName == null && el.getData() != null) {
                    facilityName = extractFacilityName(el.getData());
                }
                if (practitioner != null || facilityId != null || facilityName != null) {
                    result.put(entry.getKey(), new EventContext(practitioner, facilityId, facilityName));
                }
            }
        }
        return result;
    }

    private record EventContext(String practitioner, String facilityId, String facilityName) {}

    /**
     * When a completed step's work happened: its completed_at, which Matcher takes from the event's
     * clinical time (the time in the FHIR payload, e.g. Condition.recordedDate). It is the same time
     * the step's SLA was judged by, whatever the resource type. Null for a step not completed.
     */
    private static String completionTime(StepInstance stepInstance) {
        return stepInstance.isCompleted() && stepInstance.getCompletedAt() != null
                ? stepInstance.getCompletedAt().toString() : null;
    }

    /**
     * Extract practitioner display name from FHIR JSON data.
     * Supports: Encounter.participant[].individual, Observation.performer[], Condition.asserter
     */
    private String extractPractitioner(String jsonData) {
        try {
            JsonNode root = objectMapper.readTree(jsonData);
            // Encounter: participant[].individual — prefer Practitioner reference
            JsonNode participants = root.get("participant");
            if (participants != null && participants.isArray()) {
                String fallback = null;
                for (JsonNode p : participants) {
                    JsonNode individual = p.get("individual");
                    if (individual != null) {
                        String ref = individual.has("reference") ? individual.get("reference").asString() : null;
                        if (ref != null && ref.startsWith("Practitioner/")) {
                            return extractDisplayOrReference(individual);
                        }
                        if (fallback == null) {
                            fallback = extractDisplayOrReference(individual);
                        }
                    }
                }
                if (fallback != null) return fallback;
            }
            // Observation: performer[] — prefer Practitioner reference
            JsonNode performers = root.get("performer");
            if (performers != null && performers.isArray()) {
                String fallback = null;
                for (JsonNode perf : performers) {
                    String ref = perf.has("reference") ? perf.get("reference").asString() : null;
                    if (ref != null && ref.startsWith("Practitioner/")) {
                        return extractDisplayOrReference(perf);
                    }
                    if (fallback == null) {
                        fallback = extractDisplayOrReference(perf);
                    }
                }
                if (fallback != null) return fallback;
            }
            // Condition: asserter.display or reference
            JsonNode asserter = root.get("asserter");
            if (asserter != null) {
                String name = extractDisplayOrReference(asserter);
                if (name != null) return name;
            }
        } catch (Exception e) {
            log.debug("Failed to extract practitioner: {}", e.getMessage());
        }
        return null;
    }

    private String extractDisplayOrReference(JsonNode node) {
        if (node.has("display")) {
            return node.get("display").asString();
        }
        if (node.has("reference")) {
            return node.get("reference").asString();
        }
        return null;
    }

    /**
     * Extract facility/location name from FHIR JSON data.
     * Supports: ServiceRequest.locationReference[], Encounter.location[].location
     */
    private String extractFacilityName(String jsonData) {
        try {
            JsonNode root = objectMapper.readTree(jsonData);
            // ServiceRequest: locationReference[].display
            JsonNode locationRef = root.get("locationReference");
            if (locationRef != null && locationRef.isArray()) {
                for (JsonNode loc : locationRef) {
                    if (loc.has("display")) {
                        return loc.get("display").asString();
                    }
                    if (loc.has("reference")) {
                        return loc.get("reference").asString();
                    }
                }
            }
            // Encounter: location[].location.display
            JsonNode locations = root.get("location");
            if (locations != null && locations.isArray()) {
                for (JsonNode loc : locations) {
                    JsonNode location = loc.get("location");
                    if (location != null && location.has("display")) {
                        return location.get("display").asString();
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Failed to extract facility name: {}", e.getMessage());
        }
        return null;
    }

    /**
     * Resolve ordered action list from PlanDefinition JSON.
     * Returns list of [actionId, title, depth] tuples in definition order, recursing into nested actions.
     */
    private List<String[]> resolveOrderedActions(UUID protocolDefinitionId) {
        List<String[]> actions = new ArrayList<>();
        if (protocolDefinitionId == null) return actions;
        try {
            ProtocolDefinition pd = protocolDefinitionRepository.findById(protocolDefinitionId).orElse(null);
            if (pd != null && pd.getDefinition() != null) {
                JsonNode root = objectMapper.readTree(pd.getDefinition());
                JsonNode actionNodes = root.get("action");
                if (actionNodes != null && actionNodes.isArray()) {
                    collectActions(actionNodes, actions, 0, null);
                }
            }
        } catch (Exception e) {
            log.warn("Failed to parse protocol definition {}: {}", protocolDefinitionId, e.getMessage());
        }
        return actions;
    }

    private void collectActions(JsonNode actionNodes, List<String[]> actions, int depth, String parentId) {
        for (JsonNode action : actionNodes) {
            String id = action.has("id") ? action.get("id").asString() : null;
            String title = action.has("title") ? action.get("title").asString() : null;
            String requiredBehavior = action.has("requiredBehavior") ? action.get("requiredBehavior").asString() : null;

            // Skip fire-event intelligence actions (notifications/escalations) — not compliance steps
            if (isFireEventAction(action)) {
                continue;
            }

            if (id != null) {
                actions.add(new String[]{id, title != null ? title : formatActionId(id), String.valueOf(depth), parentId != null ? parentId : "", requiredBehavior != null ? requiredBehavior : ""});
            }
            // Recurse into nested sub-actions
            JsonNode subActions = action.get("action");
            if (subActions != null && subActions.isArray()) {
                collectActions(subActions, actions, depth + 1, id);
            }
        }
    }

    private boolean isFireEventAction(JsonNode action) {
        JsonNode type = action.get("type");
        if (type == null) return false;
        JsonNode coding = type.get("coding");
        if (coding == null || !coding.isArray()) return false;
        for (JsonNode c : coding) {
            if (c.has("code") && "fire-event".equals(c.get("code").asString())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Completion time, else the due date. (1.x fell back to overdue_date / missed_date first; in
     * 2.0.0 the first threshold an outstanding step breaches — DUE_DATE_REACHED — is its due date.)
     */
    private OffsetDateTime resolveTimestamp(StepInstance si) {
        if (si.getCompletedAt() != null) return si.getCompletedAt();
        if (si.getDueDate() != null) return si.getDueDate();
        return null;
    }

    private String formatActionId(String actionId) {
        if (actionId == null) return "Unknown Step";
        return Arrays.stream(actionId.split("-"))
                .map(w -> w.substring(0, 1).toUpperCase() + w.substring(1))
                .reduce((a, b) -> a + " " + b)
                .orElse(actionId);
    }
}
