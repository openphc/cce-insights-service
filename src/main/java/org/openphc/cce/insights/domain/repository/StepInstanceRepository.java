package org.openphc.cce.insights.domain.repository;

import org.openphc.cce.insights.domain.entity.StepInstance;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface StepInstanceRepository extends ReadOnlyRepository<StepInstance, UUID> {

    List<StepInstance> findByProtocolInstanceId(UUID protocolInstanceId);

    List<StepInstance> findByProtocolInstanceIdOrderByDueDateAsc(UUID protocolInstanceId);

    /** Returns rows of [step_status, sla_status ('' = not judged), count]. */
    List<Object[]> countByProtocolInstanceIdGroupByStatus(UUID protocolInstanceId);

    /**
     * SLA thresholds from step_sla_state_transitions (mandatory steps only — others have no row).
     * Returns rows of [stepInstanceId(UUID), dueThreshold(OffsetDateTime, DUE_DATE_REACHED.process_by),
     *                  missedThreshold(OffsetDateTime, MISSED_DATE_REACHED.process_by)]; either may be null.
     */
    List<Object[]> findSlaThresholdsByStepInstanceIdIn(List<UUID> stepInstanceIds);

    List<Object[]> findStepAnalytics(UUID protocolDefId, String district,
                                     OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findStepAnalyticsByFacility(UUID protocolDefId, String facilityId, String district,
                                                OffsetDateTime startDate, OffsetDateTime endDate);

    /** Scoped to enrollments in date range (when set) and optionally to a single facility. */
    /**
     * Every group instance of a protocol's enrollments in scope, one row each: group instance id,
     * parent group instance id (null at the top level), group action id, patient id, whether the
     * Matcher recorded it complete, and its step instances and how many are done. Those counts cover
     * only the step instances directly in it, not those of the groups nested inside.
     */
    List<Object[]> findGroupInstanceProgress(UUID protocolDefId, String facilityId, String district,
                                             OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findCompletionFunnel(UUID protocolDefId, String facilityId,
                                         OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findStepComplianceByFacility();

    List<Object[]> findStepComplianceByPractitioner();

    List<Object[]> findStepComplianceByPractitionerFiltered(OffsetDateTime startDate,
                                                            OffsetDateTime endDate,
                                                            String facilityId);

    /** Same as filtered version but scoped to a single protocol. */
    List<Object[]> findStepComplianceByPractitionerForProtocol(OffsetDateTime startDate,
                                                                OffsetDateTime endDate,
                                                                String facilityId,
                                                                UUID protocolDefinitionId);

    /** Distinct patient ids enrolled in a protocol. */
    List<String> findPatientIdsByProtocolDefinitionId(UUID protocolDefinitionId);

    /**
     * The steps of the enrolments the compliance export lists (see
     * {@link ProtocolInstanceRepository#findForComplianceExport}), in one query. The enrolments are
     * selected inside the query, so no id list is sent, whatever their number.
     */
    List<StepInstance> findForComplianceExport(UUID protocolDefinitionId, String facilityId,
                                               OffsetDateTime startDate, OffsetDateTime endDate);

    // Batch load — replaces per-instance findByProtocolInstanceId calls in paged loops
    List<StepInstance> findByProtocolInstanceIdIn(List<UUID> ids);

    // Returns one row per protocol: [protocolDefinitionId, protocolCanonical, enrollments, totalSteps, completedSteps]
    List<Object[]> findProtocolStepMetricsByFacility(String facilityId);

    // Returns single row, same order as the step_* columns of mv_daily_compliance_kpis, then the optional steps:
    // [completed, notStarted, slaMet, slaOverdue, slaMissed, slaUnjudged, completedOnTime, completedLate,
    //  totalSteps, totalEnrollments, optionalRecorded]. The step counts are of mandatory steps only
    // (required_behavior = 'must'); optionalRecorded counts the optional steps recorded.
    Object[] aggregateStepMetrics(UUID protocolDefinitionId);

    Object[] aggregateStepMetricsAll();

    Object[] aggregateStepMetricsByFacility(String facilityId);

    /** Same step-status aggregate as {@link #aggregateStepMetricsByFacility}, but over every facility
     *  in the given district (all-protocols Transactions when a district is selected). */
    Object[] aggregateStepMetricsByDistrict(String district);

    Object[] aggregateStepMetricsByProtocolAndFacility(UUID protocolDefinitionId, String facilityId);
}
