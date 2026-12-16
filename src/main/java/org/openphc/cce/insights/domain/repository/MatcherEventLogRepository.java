package org.openphc.cce.insights.domain.repository;

import org.openphc.cce.insights.domain.entity.MatcherEventLog;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface MatcherEventLogRepository extends ReadOnlyRepository<MatcherEventLog, UUID> {

    List<MatcherEventLog> findBySubjectOrderByEventTimeDesc(String subject);

    List<MatcherEventLog> findByMatcherEventIds(List<UUID> matcherEventIds);

    List<String> findDistinctFacilityIds();

    List<Object[]> findFacilityNames();

    /**
     * (facility_id, facility_name, district_name) of every facility in the {@code facility}
     * reference table, whether or not it has sent any event. Name and district are blank
     * when nobody has set them.
     */
    List<Object[]> findRegisteredFacilities();

    List<String> findDistinctPractitioners();

    /**
     * Raw candidate rows (subject, facility_id, resource data JSON) for every non-duplicate
     * inbound event whose resource type can carry a practitioner reference, within the given
     * range/facility. Callers extract the actual practitioner via {@code PractitionerExtractor}
     * rather than relying on the (currently unpopulated) {@code inbound_event_logs.practitioner_ref}
     * materialized column - see its Javadoc for why.
     */
    default List<Object[]> findPractitionerCandidateEvents(OffsetDateTime startDate, OffsetDateTime endDate,
                                                            String facilityId) {
        return findPractitionerCandidateEvents(startDate, endDate, facilityId, null);
    }

    /** Same, narrowed to one FHIR resource type (null: every type that can carry a practitioner). */
    List<Object[]> findPractitionerCandidateEvents(OffsetDateTime startDate, OffsetDateTime endDate,
                                                    String facilityId, String resourceType);

    /**
     * Resource bodies (the CloudEvent {@code data} JSON) of events that mention any of the given
     * practitioner references and carry a display, at most a few hundred. The caller reads each
     * practitioner's name from them: the patient timeline names a practitioner whose step event
     * has the reference but no display.
     */
    List<String> findPractitionerEventBodies(Collection<String> practitionerRefs);

    List<Object[]> countByResourceType(String facilityId, String source,
                                       OffsetDateTime startDate, OffsetDateTime endDate);

    /**
     * (facility_id, resource_type, count) of non-duplicate events. Each filter is optional (null:
     * no filter): one facility, one source, one FHIR resource type.
     */
    List<Object[]> countByFacility(String facilityId, String source, String resourceType,
                                   OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> countByPractitioner(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> countBySource(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findEventTrends(String interval, String facilityId, String source,
                                   String resourceType, OffsetDateTime startDate, OffsetDateTime endDate);

    /** (processing_status, count) of the events the matcher logged, optionally of one facility and/or source. */
    List<Object[]> countByProcessingStatus(String facilityId, String source,
                                           OffsetDateTime startDate, OffsetDateTime endDate);

    /**
     * Same as {@link #countByProcessingStatus}, but only events with a FHIR resource type, the events
     * {@link #countByResourceType} counts. The event summary uses it, so its total matches the
     * resource-type breakdown.
     */
    List<Object[]> countResourceEventsByProcessingStatus(String facilityId, String source,
                                                         OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findProcessingQualityBySource(String source, String facilityId,
                                                  OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findFacilityEventCounts(UUID protocolDefId, OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findActivePatientsByFacility(UUID protocolDefId, OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findFacilityPatientMapping();

    /** (facility_id, patient_id, protocol_instance_id) of the facility's enrolments with enrolled_at within [startDate, endDate]. */
    List<Object[]> findPatientsByFacility(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findPractitionerSummary();

    List<Object[]> findPractitionerSummaryFiltered(OffsetDateTime startDate, OffsetDateTime endDate,
                                                    String facilityId);
}
