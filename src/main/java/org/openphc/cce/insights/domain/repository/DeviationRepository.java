package org.openphc.cce.insights.domain.repository;

import org.openphc.cce.insights.domain.entity.Deviation;
import org.openphc.cce.insights.domain.enums.DeviationType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface DeviationRepository extends ReadOnlyRepository<Deviation, UUID> {

    List<Deviation> findByProtocolInstanceId(UUID protocolInstanceId);

    Page<Deviation> findByDeviationType(DeviationType type, Pageable pageable);

    /** One page of the deviations list, newest occurrence first; blank filters match every row. */
    List<Object[]> findFilteredDeviations(String deviationType, String facilityId,
                                          UUID protocolDefinitionId, String patientId,
                                          OffsetDateTime startDate, OffsetDateTime endDate,
                                          int lim, int offset);

    /** How many deviations the same filters match: the list's total. */
    long countFilteredDeviations(String deviationType, String facilityId,
                                 UUID protocolDefinitionId, String patientId,
                                 OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findDeviationTrends(String interval, OffsetDateTime startDate,
                                       OffsetDateTime endDate, String facilityId, String actionId);

    List<Object[]> findDeviationsByAction(UUID protocolDefId, OffsetDateTime startDate, OffsetDateTime endDate,
                                          String facilityId);

    List<Object[]> findResolutionRate(UUID protocolDefId, OffsetDateTime startDate, OffsetDateTime endDate,
                                      String facilityId);

    List<Object[]> countByTypeSince(OffsetDateTime since);

    List<Object[]> countByTypeInRange(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    List<Object[]> findRepeatDeviationPatients(int minDeviations, String facilityId,
                                               OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> countDeviationsByFacility(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate);

    /** Distinct patients, among those enrolled within [startDate, endDate], with at least one deviation. */
    long countDistinctPatientsWithDeviations(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    // Batch load full Deviation objects for a set of protocol instances
    List<Deviation> findByProtocolInstanceIdIn(List<UUID> ids);

    // Batch count — returns [protocolInstanceId, count] per instance; replaces per-instance calls
    List<Object[]> countDeviationsByProtocolInstanceIdIn(List<UUID> ids);

    // Returns one row per protocol: [protocolDefinitionId, totalDeviations]
    List<Object[]> findDeviationCountsByFacilityGroupedByProtocol(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate);

    // Returns single row: [compliantPatients, totalDeviations, overdueDevs, missedDevs, orderViolationDevs]
    Object[] aggregateDeviationMetrics(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate);

    Object[] aggregateDeviationMetricsAll(OffsetDateTime startDate, OffsetDateTime endDate);

    Object[] aggregateDeviationMetricsByFacility(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate);

    Object[] aggregateDeviationMetricsByProtocolAndFacility(UUID protocolDefinitionId, String facilityId,
                                                            OffsetDateTime startDate, OffsetDateTime endDate);
}
