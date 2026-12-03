package org.openphc.cce.insights.domain.repository;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.openphc.cce.insights.domain.entity.ProtocolInstance;
import org.openphc.cce.insights.domain.enums.ProtocolInstanceStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.openphc.cce.insights.jooq.Tables.DEVIATIONS;
import static org.openphc.cce.insights.jooq.Tables.PROTOCOL_INSTANCES;
import static org.openphc.cce.insights.jooq.Tables.STEP_INSTANCES;

@Repository
public class ProtocolInstanceRepositoryImpl
        extends AbstractClickHouseRepository<ProtocolInstance, UUID>
        implements ProtocolInstanceRepository {

    public ProtocolInstanceRepositoryImpl(DSLContext dsl) {
        super(dsl);
    }

    @Override
    protected String getTableName() {
        return PROTOCOL_INSTANCES.getName();
    }

    @Override
    protected ProtocolInstance fromRecord(Record r) {
        return toProtocolInstance(r);
    }

    /** Derived column (see protocolInstancesWithCanonical) — 2.0.0 dropped protocol_instances.protocol_canonical. */
    private static final String PROTOCOL_CANONICAL = "protocol_canonical";

    /** The generic find* methods read protocol_instances with its canonical too. */
    @Override
    protected Table<?> baseTable() {
        return protocolInstancesWithCanonical("pi");
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Result mappers
    // ══════════════════════════════════════════════════════════════════════════════

    private ProtocolInstance toProtocolInstance(Record r) {
        ProtocolInstanceStatus status = null;
        try {
            String s = r.get(PROTOCOL_INSTANCES.STATUS.getName(), String.class);
            if (s != null) status = ProtocolInstanceStatus.valueOf(s);
        } catch (Exception ignored) {}
        return ProtocolInstance.builder()
                .id(r.get(PROTOCOL_INSTANCES.ID.getName(), UUID.class))
                .protocolDefinitionId(r.get(PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName(), UUID.class))
                .patientId(r.get(PROTOCOL_INSTANCES.PATIENT_ID.getName(), String.class))
                .protocolCanonical(r.field(PROTOCOL_CANONICAL) != null ? r.get(PROTOCOL_CANONICAL, String.class) : null)
                .status(status)
                .enrolledAt(recordDateTime(r, PROTOCOL_INSTANCES.ENROLLED_AT.getName()))
                .createdAt(recordDateTime(r, PROTOCOL_INSTANCES.CREATED_AT.getName()))
                .updatedAt(recordDateTime(r, PROTOCOL_INSTANCES.UPDATED_AT.getName()))
                .build();
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Repository methods — full jOOQ DSL
    // ══════════════════════════════════════════════════════════════════════════════

    /** Excludes Debezium-propagated soft-deletes (_is_deleted=1) when FINAL merges haven't run yet. */
    private static org.jooq.Condition notDeleted() {
        return DSL.condition("pi._is_deleted = 0");
    }

    @Override
    public List<String> findDistinctPatientIds() {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        return dsl.selectDistinct(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .from(pi)
                  .where(notDeleted())
                  .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .fetch(0, String.class);
    }

    @Override
    public long countDistinctPatientsEnrolledBetween(OffsetDateTime startDate, OffsetDateTime endDate) {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        Long count = dsl.select(
                        DSL.field("uniq(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + ")", Long.class))
                    .from(pi)
                    .where(notDeleted())
                    .and(enrollmentBetween(startDate, endDate))
                    .fetchOne(0, Long.class);
        return count != null ? count : 0L;
    }

    @Override
    public List<ProtocolInstance> findByPatientId(String patientId) {
        var pi = protocolInstancesWithCanonical("pi");
        return dsl.select(DSL.asterisk())
                  .from(pi)
                  .where(notDeleted())
                  .and(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()).eq(patientId))
                  .fetch()
                  .map(this::toProtocolInstance);
    }

    @Override
    public List<ProtocolInstance> findByProtocolDefinitionId(UUID protocolDefinitionId) {
        var pi = protocolInstancesWithCanonical("pi");
        return dsl.select(DSL.asterisk())
                  .from(pi)
                  .where(notDeleted())
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefinitionId.toString()))
                  .fetch()
                  .map(this::toProtocolInstance);
    }

    @Override
    public List<ProtocolInstance> findForComplianceExport(UUID protocolDefinitionId, String facilityId,
                                                          OffsetDateTime startDate, OffsetDateTime endDate) {
        var pi = protocolInstancesWithCanonical("pi");
        org.jooq.Condition condition = notDeleted().and(enrollmentBetween(startDate, endDate));
        if (protocolDefinitionId != null) {
            condition = condition.and(DSL.condition(
                    "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                    protocolDefinitionId.toString()));
        }
        if (facilityId != null && !facilityId.isEmpty()) {
            // A patient's facility as the compliance summary attributes it (findPatientIdsAtFacility,
            // aggregateStepMetricsByFacility: mv_patient_facility_latest on patient_id).
            condition = condition.and(DSL.condition(
                    "pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()
                            + " IN (SELECT patient_id FROM mv_patient_facility_latest" + finalClause()
                            + " WHERE facility_id = ?)",
                    facilityId));
        }
        return dsl.select(DSL.asterisk())
                  .from(pi)
                  .where(condition)
                  .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()),
                           DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .fetch()
                  .map(this::toProtocolInstance);
    }

    @Override
    public List<ProtocolInstance> findEnrolledBetween(OffsetDateTime startDate, OffsetDateTime endDate) {
        var pi = protocolInstancesWithCanonical("pi");
        return dsl.select(DSL.asterisk())
                  .from(pi)
                  .where(notDeleted())
                  .and(enrollmentBetween(startDate, endDate))
                  .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()).desc())
                  .fetch()
                  .map(this::toProtocolInstance);
    }

    @Override
    public List<ProtocolInstance> findByProtocolDefinitionIdAndEnrolledBetween(UUID protocolDefinitionId,
                                                                                OffsetDateTime startDate,
                                                                                OffsetDateTime endDate) {
        var pi = protocolInstancesWithCanonical("pi");
        return dsl.select(DSL.asterisk())
                  .from(pi)
                  .where(notDeleted())
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefinitionId.toString()))
                  .and(enrollmentBetween(startDate, endDate))
                  .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()).desc())
                  .fetch()
                  .map(this::toProtocolInstance);
    }

    @Override
    public Page<ProtocolInstance> findByProtocolDefinitionId(UUID protocolDefinitionId, Pageable pageable) {
        var pi = protocolInstancesWithCanonical("pi");
        var condition = notDeleted()
                .and(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefinitionId.toString()));
        List<ProtocolInstance> content = dsl.select(DSL.asterisk())
                .from(pi)
                .where(condition)
                .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()).desc())
                .limit(pageable.getPageSize())
                .offset(pageable.getOffset())
                .fetch()
                .map(this::toProtocolInstance);
        long total = dsl.select(DSL.field("count()", Long.class))
                .from(pi)
                .where(condition)
                .fetchOne(0, Long.class);
        return new PageImpl<>(content, pageable, total);
    }

    @Override
    public List<Object[]> countByProtocolDefinitionIdGroupByStatus(UUID protocolDefId) {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        return dsl.select(
                    DSL.field("pi." + PROTOCOL_INSTANCES.STATUS.getName()),
                    DSL.field("count()", Long.class))
                  .from(pi)
                  .where(notDeleted())
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefId.toString()))
                  .groupBy(DSL.field("pi." + PROTOCOL_INSTANCES.STATUS.getName()))
                  .fetch()
                  .map(r -> new Object[]{r.value1(), r.value2()});
    }

    @Override
    public List<Object[]> findEnrollmentTrendsByFacility(UUID protocolDefId, String facilityId, String interval,
                                                          OffsetDateTime startDate, OffsetDateTime endDate) {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = DSL.table(DSL.sql("mv_patient_facility_latest pf" + finalClause()));
        String periodExpr = dateTruncExpr(interval, "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName());
        return dsl.select(
                    DSL.field(DSL.sql(periodExpr)).as("period"),
                    DSL.field("count()", Long.class).as("enrollments"))
                  .from(pi)
                  .join(pf).on(DSL.condition(
                          "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .where(notDeleted())
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefId.toString()))
                  .and(DSL.field("pf.facility_id").eq(facilityId))
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName() + " >= parseDateTime64BestEffort(?)",
                          dtStart(startDate)))
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName() + " <= parseDateTime64BestEffort(?)",
                          dtEnd(endDate)))
                  .groupBy(DSL.field(DSL.sql("period")))
                  .orderBy(DSL.field(DSL.sql("period")))
                  .fetch()
                  .map(r -> new Object[]{r.value1(), r.value2()});
    }

    @Override
    public List<Object[]> findEnrollmentTrends(UUID protocolDefId, String interval,
                                               OffsetDateTime startDate, OffsetDateTime endDate) {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        String periodExpr = dateTruncExpr(interval, "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName());
        return dsl.select(
                    DSL.field(DSL.sql(periodExpr)).as("period"),
                    DSL.field("count()", Long.class).as("enrollments"))
                  .from(pi)
                  .where(notDeleted())
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefId.toString()))
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName() + " >= parseDateTime64BestEffort(?)",
                          dtStart(startDate)))
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName() + " <= parseDateTime64BestEffort(?)",
                          dtEnd(endDate)))
                  .groupBy(DSL.field(DSL.sql("period")))
                  .orderBy(DSL.field(DSL.sql("period")))
                  .fetch()
                  .map(r -> new Object[]{r.value1(), r.value2()});
    }

    @Override
    public Page<ProtocolInstance> findByProtocolDefinitionIdAndStatus(UUID protocolDefId,
                                                                       ProtocolInstanceStatus status,
                                                                       Pageable pageable) {
        var pi = protocolInstancesWithCanonical("pi");
        var condition = notDeleted()
                .and(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(DSL.field("pi." + PROTOCOL_INSTANCES.STATUS.getName()).eq(status.name()));
        List<ProtocolInstance> content = dsl.select(DSL.asterisk())
                .from(pi)
                .where(condition)
                .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()).desc())
                .limit(pageable.getPageSize())
                .offset(pageable.getOffset())
                .fetch()
                .map(this::toProtocolInstance);
        long total = dsl.select(DSL.field("count()", Long.class))
                .from(pi)
                .where(condition)
                .fetchOne(0, Long.class);
        return new PageImpl<>(content, pageable, total);
    }

    @Override
    public Page<ProtocolInstance> findByProtocolDefinitionIdAndPatientIdContaining(UUID protocolDefId,
                                                                                    String patientId,
                                                                                    Pageable pageable) {
        String pattern = "%" + patientId.toLowerCase() + "%";
        var pi = protocolInstancesWithCanonical("pi");
        var condition = notDeleted()
                .and(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(DSL.condition(
                        "lower(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + ") LIKE ?", pattern));
        List<ProtocolInstance> content = dsl.select(DSL.asterisk())
                .from(pi)
                .where(condition)
                .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()).desc())
                .limit(pageable.getPageSize())
                .offset(pageable.getOffset())
                .fetch()
                .map(this::toProtocolInstance);
        long total = dsl.select(DSL.field("count()", Long.class))
                .from(pi)
                .where(condition)
                .fetchOne(0, Long.class);
        return new PageImpl<>(content, pageable, total);
    }

    @Override
    public List<Object[]> countPatientComplianceByFacility(OffsetDateTime startDate,
                                                            OffsetDateTime endDate) {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        // alias must come BEFORE FINAL: "table alias FINAL" is valid; "table FINAL alias" is not
        var pf = DSL.table(DSL.sql("mv_patient_facility_latest pf" + finalClause()));
        var d  = deviationsWithInstance("d");
        var si = finalAs(STEP_INSTANCES, "si");
        String zeroUuid = "toUUID('00000000-0000-0000-0000-000000000000')";
        // Clinical OCCURRENCE date of the deviation (when it happened) from the SLA threshold it
        // breached, keyed by type — NOT detected_at (when our system flagged it). Mirrors
        // DeviationRepositoryImpl.occurredAt() (sla = slaThresholds()).
        String devType = "d." + DEVIATIONS.DEVIATION_TYPE.getName();
        String occurredAt = "coalesce(multiIf("
                + devType + " = 'OVERDUE', sla.due_threshold, "
                + devType + " = 'MISSED', sla.missed_threshold, "
                + devType + " = 'ORDER_VIOLATION', si." + STEP_INSTANCES.COMPLETED_AT.getName() + ", "
                + "CAST(NULL AS Nullable(DateTime64(6)))), si." + STEP_INSTANCES.DUE_DATE.getName()
                + ", d." + DEVIATIONS.DETECTED_AT.getName() + ")";

        // Date clause reused by the deviation aggregates so non-compliant patients AND the deviation
        // count come from the SAME enrolled-in-range cohort as tracked (keeps the leaderboard row
        // internally consistent — see FacilityRankingService).
        String devDateClause =
                (startDate != null ? " AND " + occurredAt + " >= parseDateTime64BestEffort('" + startDate + "')" : "")
              + (endDate   != null ? " AND " + occurredAt + " <= parseDateTime64BestEffort('" + endDate   + "')" : "");
        String nonCompliantExpr = "uniqIf(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()
                + ", d.id != " + zeroUuid + devDateClause + ")";
        // Deviations DETECTED in range for this cohort (count of deviation rows, matches the column).
        String deviationCountExpr = "uniqIf(d." + DEVIATIONS.ID.getName()
                + ", d.id != " + zeroUuid + devDateClause + ")";

        // RI-36 — tracked cohort is "patients whose events are considered by a protocol in the range"
        // (matched-event activity by event_time), NOT enrolled_at. Mirrors the Dashboard card
        // (InboundEventRepository.countDistinctPatientsWithMatchedEvents) so the drill-down reconciles
        // with it. Facility attribution stays via mv_patient_facility_latest (patient's current
        // facility), unchanged — only cohort MEMBERSHIP swaps from enrolled-in-range to active-in-range.
        String matchedCohortClause =
                "pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + " IN ("
                + " SELECT iel.subject FROM inbound_event_logs iel" + finalClause()
                + " WHERE iel.status = 'ACCEPTED' AND iel.subject != ''"
                + " AND iel.cloudevents_id IN (SELECT cel.cloudevents_id FROM matcher_event_logs cel"
                + finalClause() + " WHERE cel.processing_status = 'MATCHED')"
                + (startDate != null ? " AND iel.event_time >= parseDateTime64BestEffort('" + startDate + "')" : "")
                + (endDate   != null ? " AND iel.event_time <= parseDateTime64BestEffort('" + endDate   + "')" : "")
                + ")";

        return dsl.select(
                    DSL.field("pf.facility_id", String.class),
                    DSL.field("uniq(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + ")", Long.class),
                    DSL.field(DSL.sql(nonCompliantExpr), Long.class),
                    DSL.field(DSL.sql(deviationCountExpr), Long.class))
                  .from(pi)
                  .join(pf).on(DSL.condition(
                          "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .leftJoin(d).on(DSL.condition(
                          "d." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                  .leftJoin(si).on(DSL.condition(
                          "d." + DEVIATIONS.STEP_INSTANCE_ID.getName() + " = si.id"))
                  .leftJoin(slaThresholds()).on(DSL.condition(
                          "sla.step_instance_id = d." + DEVIATIONS.STEP_INSTANCE_ID.getName()))
                  .where(notDeleted())
                  .and(DSL.field("pf.facility_id").ne(""))
                  .and(DSL.condition(matchedCohortClause))
                  .groupBy(DSL.field("pf.facility_id"))
                  .orderBy(DSL.field("pf.facility_id"))
                  .fetch()
                  .map(r -> new Object[]{
                          r.get(0, String.class),
                          toLong(r.get(1)),
                          toLong(r.get(2)),
                          toLong(r.get(3))
                  });
    }

    @Override
    public long[] countPatientCohortForFacility(String facilityId,
                                                OffsetDateTime startDate, OffsetDateTime endDate) {
        if (facilityId == null || facilityId.isEmpty()) {
            return new long[]{0L, 0L};
        }
        for (Object[] row : countPatientComplianceByFacility(startDate, endDate)) {
            if (facilityId.equals(row[0])) {
                return new long[]{
                        ((Number) row[1]).longValue(),
                        ((Number) row[2]).longValue()
                };
            }
        }
        return new long[]{0L, 0L};
    }

    @Override
    public long countDistinctPatientsForFacility(String facilityId,
                                                  OffsetDateTime startDate, OffsetDateTime endDate) {
        if (facilityId == null || facilityId.isEmpty()) {
            return 0L;
        }
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = DSL.table(DSL.sql("mv_patient_facility_latest pf" + finalClause()));
        Long count = dsl.select(
                        DSL.field("uniq(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + ")", Long.class))
                    .from(pi)
                    .join(pf).on(DSL.condition(
                            "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                    .where(notDeleted())
                    .and(DSL.field("pf.facility_id").eq(facilityId))
                    .and(enrollmentBetween(startDate, endDate))
                    .fetchOne(0, Long.class);
        return count != null ? count : 0L;
    }

    @Override
    public List<String> findPatientIdsAtFacility(String facilityId) {
        if (facilityId == null || facilityId.isEmpty()) {
            return java.util.List.of();
        }
        // mv_patient_facility_latest is ReplacingMergeTree(last_seen) ORDER BY patient_id — one row
        // per patient (current facility). FINAL dedups any un-merged rows so we read the latest.
        return dsl.selectDistinct(DSL.field("patient_id", String.class))
                  .from(DSL.table(DSL.sql("mv_patient_facility_latest" + finalClause())))
                  .where(DSL.field("facility_id").eq(facilityId))
                  .fetch(0, String.class);
    }

    @Override
    public List<ProtocolInstance> findByProtocolDefinitionIdWithActivityBetween(UUID protocolDefinitionId,
                                                                                 OffsetDateTime startDate,
                                                                                 OffsetDateTime endDate) {
        // RI-36 "Activity" mode — instances of this protocol whose patient is ACTIVE in the range:
        // has an ACCEPTED inbound event with clinical event_time in range that was considered by a
        // protocol (matcher_event_logs.processing_status='MATCHED'). This replaces the old
        // step_instances.updated_at basis (a system/CDC write time bumped by reprocessing/backfills,
        // not clinical activity). event_time makes Activity mode reconcile with the Dashboard
        // "Service Compliance" card, the Facility Ranking drill-down, and the Deviations page — all
        // clinical-time. Since instances are already scoped to this protocol, this is effectively
        // "enrolled in protocol X AND active in range" (matcher_event_logs carries no protocol
        // link, so per-protocol matched-event attribution is not available).
        var pi = protocolInstancesWithCanonical("pi");
        return dsl.select(DSL.asterisk())
                  .from(pi)
                  .where(notDeleted())
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefinitionId.toString()))
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + " IN ("
                          + " SELECT iel.subject FROM inbound_event_logs iel" + finalClause()
                          + " WHERE iel.status = 'ACCEPTED' AND iel.subject != ''"
                          + " AND iel.cloudevents_id IN (SELECT cel.cloudevents_id FROM matcher_event_logs cel"
                          + finalClause() + " WHERE cel.processing_status = 'MATCHED')"
                          + " AND iel.event_time >= parseDateTime64BestEffort(?)"
                          + " AND iel.event_time <= parseDateTime64BestEffort(?))",
                          dtStart(startDate), dtEnd(endDate)))
                  .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()).desc())
                  .fetch()
                  .map(this::toProtocolInstance);
    }

    private org.jooq.Condition enrollmentBetween(OffsetDateTime startDate, OffsetDateTime endDate) {
        String enrolledAt = "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName();
        org.jooq.Condition condition = DSL.trueCondition();
        if (startDate != null) {
            condition = condition.and(DSL.condition(
                    enrolledAt + " >= parseDateTime64BestEffort(?)", startDate.toString()));
        }
        if (endDate != null) {
            condition = condition.and(DSL.condition(
                    enrolledAt + " <= parseDateTime64BestEffort(?)", endDate.toString()));
        }
        return condition;
    }

    private static long toLong(Object v) {
        return v == null ? 0L : ((Number) v).longValue();
    }
}
