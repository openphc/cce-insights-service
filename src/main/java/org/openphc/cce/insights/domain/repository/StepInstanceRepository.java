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

    List<Object[]> findStepAnalytics(UUID protocolDefId, OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findStepAnalyticsByFacility(UUID protocolDefId, String facilityId,
                                               OffsetDateTime startDate, OffsetDateTime endDate);

    /**
     * Every group instance of a protocol's enrollments in scope, one row each: group instance id,
     * parent group instance id (null at the top level), group action id, patient id, whether the
     * Matcher recorded it complete, and its step instances and how many are done. Those counts cover
     * only the step instances directly in it, not those of the groups nested inside.
     */
    List<Object[]> findGroupInstanceProgress(UUID protocolDefId, String facilityId,
                                             OffsetDateTime startDate, OffsetDateTime endDate);

    /** Per action: patients who reached it and completed it, of the patients seen at a facility in the {@link FacilityScope} (null: all). */
    List<Object[]> findCompletionFunnel(UUID protocolDefId, OffsetDateTime startDate, OffsetDateTime endDate,
                                        String facilityId);

    List<Object[]> findStepComplianceByFacility(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findReferralEventCountsByFacility(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate);

    List<Object[]> findStepComplianceByPractitioner();

    List<Object[]> findStepComplianceByPractitionerFiltered(OffsetDateTime startDate,
                                                            OffsetDateTime endDate,
                                                            String facilityId);

    /**
     * Step compliance (total/completed) grouped by patient_id, for a specific set of patients.
     * Used by PractitionerRankingService to roll patient-level compliance up to a practitioner
     * once the practitioner-to-patient mapping is resolved in Java (see PractitionerExtractor)
     * rather than via the unpopulated inbound_event_logs.practitioner_ref column. Only the steps of
     * enrolments within [startDate, endDate] count, as for a facility; a null bound is open.
     */
    List<Object[]> findStepComplianceByPatientIds(List<String> patientIds,
                                                  OffsetDateTime startDate, OffsetDateTime endDate);

    /**
     * The steps of the enrolments the compliance export lists (see
     * {@link ProtocolInstanceRepository#findForComplianceExport}), in one query. The enrolments are
     * selected inside the query, so no id list is sent, whatever their number.
     */
    List<StepInstance> findForComplianceExport(UUID protocolDefinitionId, String facilityId,
                                               OffsetDateTime startDate, OffsetDateTime endDate);

    // Batch load — replaces per-instance findByProtocolInstanceId calls in paged loops
    List<StepInstance> findByProtocolInstanceIdIn(List<UUID> ids);

    /**
     * Per-facility patient risk counts (on-track / at-risk / non-compliant), aggregated entirely
     * in ClickHouse. Replaces the previous approach of loading every protocol_instance and step_instance
     * into Java and joining them there, which broke on dev once the IN (...) clause grew past a few
     * hundred ids (ClickHouse HTTP transport rejected the request — Code: 62, transport error: 400).
     * Returns one row per facility: [facilityId, nonCompliantCount, atRiskCount, onTrackCount].
     */
    List<Object[]> findAtRiskHotspotCounts(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate);

    // Returns one row per protocol: [protocolDefinitionId, protocolCanonical, enrollments, totalSteps, completedSteps]
    List<Object[]> findProtocolStepMetricsByFacility(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate);

    // Returns single row, same order as the step_* columns of mv_daily_compliance_kpis, then the optional steps:
    // [completed, notStarted, slaMet, slaOverdue, slaMissed, slaUnjudged, completedOnTime, completedLate,
    //  totalSteps, totalEnrollments, optionalRecorded]. The step counts are of mandatory steps only
    // (required_behavior = 'must'); optionalRecorded counts the optional steps recorded.
    Object[] aggregateStepMetrics(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate);

    Object[] aggregateStepMetricsAll(OffsetDateTime startDate, OffsetDateTime endDate);

    Object[] aggregateStepMetricsByFacility(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate);

    Object[] aggregateStepMetricsByProtocolAndFacility(UUID protocolDefinitionId, String facilityId,
                                                       OffsetDateTime startDate, OffsetDateTime endDate);

    /**
     * Hand-off counts per step: for each step in {@code actionIds} whose due date falls in [startDate, endDate], one
     * row [action_id, total, completed, on_time, completed_late, overdue_open, pending, median_seconds].
     * Completed steps with no deadline judgement (optional steps, or data from before the step had a deadline) are
     * left out. {@code fromActionIds} (same order, may hold nulls) names the step each hand-off starts from, in the
     * same step group: median_seconds is the median time between the two, NULL when none can be measured.
     * {@code facilityId} is a {@link FacilityScope}: only the hand-offs of patients seen at a facility in it.
     */
    java.util.List<Object[]> findHandoffMetrics(java.util.List<String> actionIds, java.util.List<String> fromActionIds,
                                                OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);
}
