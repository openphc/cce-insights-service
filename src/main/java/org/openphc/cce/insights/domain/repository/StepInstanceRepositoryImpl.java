package org.openphc.cce.insights.domain.repository;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.openphc.cce.insights.domain.entity.StepInstance;
import org.openphc.cce.insights.domain.enums.SlaStatus;
import org.openphc.cce.insights.domain.enums.StepStatus;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.openphc.cce.insights.jooq.Tables.DEVIATIONS;
import static org.openphc.cce.insights.jooq.Tables.INBOUND_EVENT_LOGS;
import static org.openphc.cce.insights.jooq.Tables.MV_PATIENT_FACILITY_LATEST;
import static org.openphc.cce.insights.jooq.Tables.PROTOCOL_INSTANCES;
import static org.openphc.cce.insights.jooq.Tables.STEP_GROUP_INSTANCES;
import static org.openphc.cce.insights.jooq.Tables.STEP_INSTANCES;

@Repository
public class StepInstanceRepositoryImpl
        extends AbstractClickHouseRepository<StepInstance, UUID>
        implements StepInstanceRepository {

    public StepInstanceRepositoryImpl(DSLContext dsl) {
        super(dsl);
    }

    @Override
    protected String getTableName() {
        return STEP_INSTANCES.getName();
    }

    @Override
    protected StepInstance fromRecord(Record r) {
        return toStepInstance(r);
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // ClickHouse aggregate function helpers
    // ══════════════════════════════════════════════════════════════════════════════

    private static Field<Long> uniq(String columnExpr) {
        return DSL.field("uniq(" + columnExpr + ")", Long.class);
    }

    private static Field<Long> uniqIf(String columnExpr, String condition) {
        return DSL.field("uniqIf(" + columnExpr + ", " + condition + ")", Long.class);
    }

    private static Field<Double> avgIf(String expression, String condition) {
        return DSL.field("avgIf(" + expression + ", " + condition + ")", Double.class);
    }

    private static Field<Double> medianIf(String expression, String condition) {
        return DSL.field("medianIf(" + expression + ", " + condition + ")", Double.class);
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Reusable sub-query builders
    // ══════════════════════════════════════════════════════════════════════════════

    /**
     * Derives the "completed_steps" aggregate field — steps with step_status COMPLETED
     * that have no deviation record (1.x also counted SKIPPED, which 2.0.0 dropped). Uses a LEFT
     * JOIN on deviations (alias "d") rather than a subquery inside the aggregate, because
     * ClickHouse does not support subqueries inside aggregate function conditions (Code 62 syntax error).
     * The caller must add: LEFT JOIN finalAs(DEVIATIONS, "d") ON d.step_instance_id = si.id
     */
    private Field<Long> completedStepsAggregate(String stepAlias) {
        // ClickHouse LEFT JOIN on non-Nullable UUID columns returns the zero UUID (not NULL)
        // for unmatched rows, so isNull(d.id) is always false. Compare against zero UUID instead.
        return DSL.field(
                "uniqIf(" + stepAlias + ".id, " + stepAlias + "." + STEP_INSTANCES.STEP_STATUS.getName() +
                " = 'COMPLETED' AND d.id = toUUID('00000000-0000-0000-0000-000000000000'))",
                Long.class
        ).as("completed_steps");
    }

    /**
     * Subquery that returns distinct (subject, practitioner_ref) pairs from
     * inbound_event_logs — joined onto protocol instances to resolve practitioner info.
     */
    private Table<?> practitionerPairsSubquery() {
        var inboundEventLogs = finalAs(INBOUND_EVENT_LOGS, "iel");
        return dsl.select(
                    DSL.field("iel." + INBOUND_EVENT_LOGS.SUBJECT.getName()),
                    DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()))
                .from(inboundEventLogs)
                .where(DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()).ne(""))
                .groupBy(
                    DSL.field("iel." + INBOUND_EVENT_LOGS.SUBJECT.getName()),
                    DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()))
                .asTable("iel");
    }

    /**
     * Same as practitionerPairsSubquery() but with date-range and facility filters applied.
     * All filter values are passed as bind parameters — jOOQ handles parameterisation safely.
     */
    private Table<?> practitionerPairsSubqueryFiltered(OffsetDateTime startDate,
                                                        OffsetDateTime endDate,
                                                        String facilityId) {
        String fid = str(facilityId);
        var inboundEventLogs = finalAs(INBOUND_EVENT_LOGS, "iel");
        return dsl.select(
                    DSL.field("iel." + INBOUND_EVENT_LOGS.SUBJECT.getName()),
                    DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()))
                .from(inboundEventLogs)
                .where(DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()).ne(""))
                .and(DSL.condition(
                        "iel." + INBOUND_EVENT_LOGS.EVENT_TIME.getName() + " >= parseDateTime64BestEffort(?)",
                        dtStart(startDate)))
                .and(DSL.condition(
                        "iel." + INBOUND_EVENT_LOGS.EVENT_TIME.getName() + " <= parseDateTime64BestEffort(?)",
                        dtEnd(endDate)))
                .and(DSL.condition(
                        "? = '' OR iel." + INBOUND_EVENT_LOGS.FACILITY_ID.getName() + " = ?",
                        fid, fid))
                .groupBy(
                    DSL.field("iel." + INBOUND_EVENT_LOGS.SUBJECT.getName()),
                    DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()))
                .asTable("iel");
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Result mappers
    // ══════════════════════════════════════════════════════════════════════════════

    /**
     * Maps a jOOQ Record to StepInstance.
     * Column names come directly from generated field metadata — no intermediate constants.
     * If a column is renamed in ClickHouse and generateJooq is re-run, the .getName()
     * call here breaks at compile time, surfacing the mismatch immediately.
     */
    private StepInstance toStepInstance(Record r) {
        StepStatus stepStatus = null;
        try { stepStatus = StepStatus.valueOf(r.get(STEP_INSTANCES.STEP_STATUS.getName(), String.class)); }
        catch (Exception ignored) {}

        // sla_status is '' until the Step SLA Service reaches a verdict — kept as null here.
        SlaStatus slaStatus = null;
        try {
            String slaStr = r.get(STEP_INSTANCES.SLA_STATUS.getName(), String.class);
            if (slaStr != null && !slaStr.isEmpty()) slaStatus = SlaStatus.valueOf(slaStr);
        } catch (Exception ignored) {}

        Integer repeatIdx = r.get(STEP_INSTANCES.REPEAT_INDEX.getName(), Integer.class);
        return StepInstance.builder()
                .id(r.get(STEP_INSTANCES.ID.getName(), UUID.class))
                .protocolInstanceId(r.get(STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName(), UUID.class))
                .actionId(r.get(STEP_INSTANCES.ACTION_ID.getName(), String.class))
                .stepGroupInstanceId(parseUUID(r.get(STEP_INSTANCES.STEP_GROUP_INSTANCE_ID.getName(), String.class)))
                .repeatIndex(repeatIdx != null ? repeatIdx : 0)
                .stepStatus(stepStatus)
                .slaStatus(slaStatus)
                .dueDate(recordDateTime(r, STEP_INSTANCES.DUE_DATE.getName()))
                .completedAt(recordDateTime(r, STEP_INSTANCES.COMPLETED_AT.getName()))
                .completedBySource(r.get(STEP_INSTANCES.COMPLETED_BY_SOURCE.getName(), String.class))
                .matchedEventId(parseUUID(r.get(STEP_INSTANCES.MATCHED_EVENT_ID.getName(), String.class)))
                .requiredBehavior(r.get(STEP_INSTANCES.REQUIRED_BEHAVIOR.getName(), String.class))
                .build();
    }

    /** Maps a step-analytics Record (11 columns) to Object[]. */
    private static Object[] toStepAnalyticsRow(Record r) {
        return new Object[]{
                r.get(STEP_INSTANCES.ACTION_ID.getName(), String.class),
                r.get("total_instances",         Long.class),
                r.get("completed_count",         Long.class),
                r.get("completed_on_time_count", Long.class),
                r.get("completed_late_count",    Long.class),
                r.get("overdue_count",           Long.class),
                r.get("missed_count",            Long.class),
                r.get("not_started_count",       Long.class),
                r.get("sla_unjudged_count",      Long.class),
                r.get("avg_days_to_complete",    Double.class),
                r.get("median_days_to_complete", Double.class),
                r.get("step_instance_count",     Long.class),
                r.get("completed_step_instance_count", Long.class)
        };
    }

    /**
     * Per-action patient counts shared by the two step-analytics queries (aliases si, pi).
     * 2.0.0 two-status model: step_status says whether the step was recorded, sla_status whether it
     * was on time. overdue/missed are SLA verdicts, so they include steps completed after the
     * threshold; completed_on_time = COMPLETED+MET, completed_late = COMPLETED+OVERDUE|MISSED.
     */
    private static List<Field<?>> stepAnalyticsFields() {
        String patient = "pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName();
        String status  = "si." + STEP_INSTANCES.STEP_STATUS.getName();
        String sla     = "si." + STEP_INSTANCES.SLA_STATUS.getName();
        String daysToComplete = "dateDiff('second', si.due_date, si.completed_at) / 86400.0";
        String wasCompleted   = status + " = 'COMPLETED' AND isNotNull(si.due_date)";
        return List.of(
                DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName())
                   .as(STEP_INSTANCES.ACTION_ID.getName()),
                uniq(patient).as("total_instances"),
                uniqIf(patient, status + " = 'COMPLETED'").as("completed_count"),
                uniqIf(patient, status + " = 'COMPLETED' AND " + sla + " = 'MET'").as("completed_on_time_count"),
                uniqIf(patient, status + " = 'COMPLETED' AND " + sla + " IN ('OVERDUE','MISSED')").as("completed_late_count"),
                uniqIf(patient, sla + " = 'OVERDUE'").as("overdue_count"),
                uniqIf(patient, sla + " = 'MISSED'").as("missed_count"),
                uniqIf(patient, status + " = 'NOT_STARTED'").as("not_started_count"),
                uniqIf(patient, sla + " = ''").as("sla_unjudged_count"),
                avgIf(daysToComplete, wasCompleted).as("avg_days_to_complete"),
                medianIf(daysToComplete, wasCompleted).as("median_days_to_complete"),
                // Step instances rather than patients: a step in a group that repeats, such as one
                // visit per day, has one per visit.
                DSL.field("count()", Long.class).as("step_instance_count"),
                DSL.field("countIf(" + status + " = 'COMPLETED')", Long.class).as("completed_step_instance_count"));
    }

    /**
     * Step-metric aggregate shared by the aggregateStepMetrics* methods (aliases si, pi; si is
     * LEFT-joined, so a pi with no steps yields one row with step_status '' — every count below
     * excludes it). Column order = {@link StepInstanceRepository#aggregateStepMetrics}: the step_*
     * columns of mv_daily_compliance_kpis, then optional_recorded.
     *
     * <p>Only mandatory steps (required_behavior = 'must') are counted: they alone have an SLA and
     * are expected of every patient. An optional step gets a step instance only when it is recorded,
     * so it would always read completed and never judged; it is counted apart, in optional_recorded.
     * The enrolments count every enrolment.
     */
    private static List<Field<?>> stepMetricsFields() {
        String must   = "si." + STEP_INSTANCES.REQUIRED_BEHAVIOR.getName() + " = 'must' AND ";
        String status = "si." + STEP_INSTANCES.STEP_STATUS.getName();
        String sla    = "si." + STEP_INSTANCES.SLA_STATUS.getName();
        return List.of(
                DSL.field("countIf(" + must + status + " = 'COMPLETED')",                         Long.class).as("completed"),
                DSL.field("countIf(" + must + status + " = 'NOT_STARTED')",                       Long.class).as("not_started"),
                DSL.field("countIf(" + must + sla + " = 'MET')",                                  Long.class).as("sla_met"),
                DSL.field("countIf(" + must + sla + " = 'OVERDUE')",                              Long.class).as("sla_overdue"),
                DSL.field("countIf(" + must + sla + " = 'MISSED')",                               Long.class).as("sla_missed"),
                DSL.field("countIf(" + must + status + " != '' AND " + sla + " = '')",           Long.class).as("sla_unjudged"),
                DSL.field("countIf(" + must + status + " = 'COMPLETED' AND " + sla + " = 'MET')", Long.class).as("completed_on_time"),
                DSL.field("countIf(" + must + status + " = 'COMPLETED' AND " + sla + " IN ('OVERDUE','MISSED'))",
                                                                                                  Long.class).as("completed_late"),
                DSL.field("countIf(" + must + status + " != '')",                                 Long.class).as("total_steps"),
                DSL.field("uniq(pi.id)",                                                          Long.class).as("total_enrollments"),
                DSL.field("countIf(si." + STEP_INSTANCES.REQUIRED_BEHAVIOR.getName() + " != 'must' AND "
                        + status + " = 'COMPLETED')",                                             Long.class).as("optional_recorded"));
    }

    /** Maps a compliance Record (groupBy column, total_steps, completed_steps) to Object[]. */
    private static Object[] toComplianceRow(Record r, String groupByCol) {
        return new Object[]{
                r.get(groupByCol,        String.class),
                r.get("total_steps",     Long.class),
                r.get("completed_steps", Long.class)
        };
    }

    /** Maps a completion-funnel Record (action_id, reached, completed) to Object[]. */
    private static Object[] toFunnelRow(Record r) {
        return new Object[]{
                r.get(STEP_INSTANCES.ACTION_ID.getName(), String.class),
                r.get("reached_count",   Long.class),
                r.get("completed_count", Long.class)
        };
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Repository methods — full jOOQ DSL
    // ══════════════════════════════════════════════════════════════════════════════

    @Override
    public List<StepInstance> findByProtocolInstanceId(UUID protocolInstanceId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        return dsl.select(DSL.asterisk())
                  .from(stepInstances)
                  .where(DSL.condition(
                          "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = toUUID(?)",
                          protocolInstanceId.toString()))
                  .fetch()
                  .map(this::toStepInstance);
    }

    @Override
    public List<StepInstance> findByProtocolInstanceIdIn(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<String> idStrings = ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList());
        var si = finalAs(STEP_INSTANCES, "si");
        List<StepInstance> result = new java.util.ArrayList<>();
        for (List<String> chunk : chunkIds(idStrings)) {
            result.addAll(dsl.select(DSL.asterisk())
                    .from(si)
                    .where(DSL.field("si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName()).in(chunk))
                    .fetch()
                    .map(this::toStepInstance));
        }
        return result;
    }

    @Override
    public List<StepInstance> findForComplianceExport(UUID protocolDefinitionId, String facilityId,
                                                      OffsetDateTime startDate, OffsetDateTime endDate) {
        // One query with a sub-select, not one per chunk of enrolment ids: step_instances is sorted
        // by id, so each query on protocol_instance_id reads the whole table.
        var si = finalAs(STEP_INSTANCES, "si");
        var exportedEnrolments = dsl.select(DSL.field("pi." + PROTOCOL_INSTANCES.ID.getName()))
                .from(finalAs(PROTOCOL_INSTANCES, "pi"))
                .where(inComplianceExport(protocolDefinitionId, facilityId, startDate, endDate));
        return dsl.select(DSL.asterisk())
                  .from(si)
                  .where(DSL.field("si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName()).in(exportedEnrolments))
                  .fetch()
                  .map(this::toStepInstance);
    }

    @Override
    public List<Object[]> findProtocolStepMetricsByFacility(String facilityId) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = protocolInstancesWithCanonical("pi");
        var pf = MV_PATIENT_FACILITY_LATEST.as("pf");
        String status = "si." + STEP_INSTANCES.STEP_STATUS.getName();

        return dsl.select(
                    DSL.field("pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName()),
                    DSL.field("any(pi.protocol_canonical)").as("protocol_canonical"),
                    DSL.field("uniq(pi.id)", Long.class).as("enrollments"),
                    DSL.field("countIf(" + status + " != '')", Long.class).as("total_steps"),
                    DSL.field("countIf(" + status + " = 'COMPLETED')", Long.class).as("completed_steps")
                )
                .from(pi)
                .join(pf).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.field("pf.facility_id").eq(facilityId))
                .groupBy(DSL.field("pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName()))
                .fetch()
                .map(r -> new Object[]{
                        r.get(0, String.class),
                        r.get(1, String.class),
                        r.get(2, Long.class),
                        r.get(3, Long.class),
                        r.get(4, Long.class)
                });
    }

    @Override
    public List<StepInstance> findByProtocolInstanceIdOrderByDueDateAsc(UUID protocolInstanceId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        return dsl.select(DSL.asterisk())
                  .from(stepInstances)
                  .where(DSL.condition(
                          "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = toUUID(?)",
                          protocolInstanceId.toString()))
                  .orderBy(DSL.field("si." + STEP_INSTANCES.DUE_DATE.getName()).asc())
                  .fetch()
                  .map(this::toStepInstance);
    }

    @Override
    public List<Object[]> countByProtocolInstanceIdGroupByStatus(UUID protocolInstanceId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        return dsl.select(
                    DSL.field("si." + STEP_INSTANCES.STEP_STATUS.getName()),
                    DSL.field("si." + STEP_INSTANCES.SLA_STATUS.getName()),
                    DSL.count())
                  .from(stepInstances)
                  .where(DSL.condition(
                          "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = toUUID(?)",
                          protocolInstanceId.toString()))
                  .groupBy(
                          DSL.field("si." + STEP_INSTANCES.STEP_STATUS.getName()),
                          DSL.field("si." + STEP_INSTANCES.SLA_STATUS.getName()))
                  .fetch()
                  .map(r -> new Object[]{r.value1(), r.value2(), r.value3()});
    }

    @Override
    public List<Object[]> findSlaThresholdsByStepInstanceIdIn(List<UUID> stepInstanceIds) {
        if (stepInstanceIds == null || stepInstanceIds.isEmpty()) return List.of();
        List<String> idStrings = stepInstanceIds.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList());
        List<Object[]> result = new java.util.ArrayList<>();
        for (List<String> chunk : chunkIds(idStrings)) {
            result.addAll(dsl.select(
                        DSL.field("sla.step_instance_id"),
                        DSL.field("sla.due_threshold").as("due_threshold"),
                        DSL.field("sla.missed_threshold").as("missed_threshold"))
                    .from(slaThresholds())
                    .where(DSL.field("sla.step_instance_id").in(chunk))
                    .fetch()
                    .map(r -> new Object[]{
                            parseUUID(r.get(0, String.class)),
                            recordDateTime(r, "due_threshold"),
                            recordDateTime(r, "missed_threshold")}));
        }
        return result;
    }

    @Override
    public List<Object[]> findStepAnalytics(UUID protocolDefId, String district,
                                            OffsetDateTime startDate, OffsetDateTime endDate) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");

        return dsl.select(stepAnalyticsFields())
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(matchedActivityBetween(district, startDate, endDate))
                .groupBy(DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName()))
                .fetch()
                .map(StepInstanceRepositoryImpl::toStepAnalyticsRow);
    }

    @Override
    public List<Object[]> findStepAnalyticsByFacility(UUID protocolDefId, String facilityId, String district,
                                                       OffsetDateTime startDate, OffsetDateTime endDate) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var patientFacility = MV_PATIENT_FACILITY_LATEST.as("pf");

        return dsl.select(stepAnalyticsFields())
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(patientFacility).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(DSL.field("pf.facility_id").eq(facilityId))
                .and(matchedActivityBetween(district, startDate, endDate))
                .groupBy(DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName()))
                .fetch()
                .map(StepInstanceRepositoryImpl::toStepAnalyticsRow);
    }

    @Override
    public List<Object[]> findGroupInstanceProgress(UUID protocolDefId, String facilityId, String district,
                                                    OffsetDateTime startDate, OffsetDateTime endDate) {
        var groupInstances = finalAs(STEP_GROUP_INSTANCES, "g");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        // Step instances per group instance, counting only the ones directly in it. The caller adds
        // those of the groups nested inside.
        var stepCounts = DSL.table(DSL.sql(
                "(SELECT step_group_instance_id AS gid, count() AS steps,"
                        + " countIf(step_status = 'COMPLETED') AS done"
                        + " FROM step_instances" + finalClause()
                        + " WHERE isNotNull(step_group_instance_id)"
                        + " AND protocol_instance_id IN (SELECT id FROM protocol_instances" + finalClause()
                        + " WHERE protocol_definition_id = toUUID(?))"
                        + " GROUP BY step_group_instance_id) sc", protocolDefId.toString()));

        var select = dsl.select(
                    DSL.field("toString(g.id)", String.class).as("group_instance_id"),
                    DSL.field("toString(g.parent_group_instance_id)", String.class).as("parent_group_instance_id"),
                    DSL.field("g.group_action_id", String.class).as("group_action_id"),
                    DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), String.class).as("patient_id"),
                    DSL.field("isNotNull(g.completed_at)", Boolean.class).as("recorded_complete"),
                    DSL.field("sc.steps", Long.class).as("steps"),
                    DSL.field("sc.done", Long.class).as("done"))
                .from(groupInstances)
                .join(protocolInstances).on(DSL.condition("g.protocol_instance_id = pi.id"))
                .leftJoin(stepCounts).on(DSL.condition("sc.gid = g.id"));
        var withFacility = (facilityId != null && !facilityId.isEmpty())
                ? select.join(MV_PATIENT_FACILITY_LATEST.as("pf")).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                : select;
        var query = withFacility
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(matchedActivityBetween(district, startDate, endDate));
        if (facilityId != null && !facilityId.isEmpty()) {
            query = query.and(DSL.field("pf.facility_id").eq(facilityId));
        }
        return query.fetch().map(r -> new Object[]{
                parseUUID(r.get("group_instance_id", String.class)),
                parseUUID(r.get("parent_group_instance_id", String.class)),
                r.get("group_action_id", String.class),
                r.get("patient_id", String.class),
                Boolean.TRUE.equals(r.get("recorded_complete", Boolean.class)),
                r.get("steps", Long.class) != null ? r.get("steps", Long.class) : 0L,
                r.get("done", Long.class) != null ? r.get("done", Long.class) : 0L});
    }

    @Override
    public List<Object[]> findCompletionFunnel(UUID protocolDefId, String facilityId,
                                                OffsetDateTime startDate, OffsetDateTime endDate) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        boolean hasFacility = facilityId != null && !facilityId.isEmpty();

        var select = dsl.select(
                    DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName())
                       .as(STEP_INSTANCES.ACTION_ID.getName()),
                    uniq("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()).as("reached_count"),
                    uniqIf("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(),
                            "si." + STEP_INSTANCES.STEP_STATUS.getName() + " = 'COMPLETED'").as("completed_count")
                );
        var from = select.from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"));
        var withFacility = hasFacility
                ? from.join(MV_PATIENT_FACILITY_LATEST.as("pf")).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                : from;
        var where = withFacility.where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(enrolledBetween(startDate, endDate));
        if (hasFacility) {
            where = where.and(DSL.field("pf.facility_id").eq(facilityId));
        }
        return where
                .groupBy(DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName()))
                .fetch()
                .map(StepInstanceRepositoryImpl::toFunnelRow);
    }

    /** Optional enrollment-date guard: matches the same predicate used in protocol_instance repo. */
    private static org.jooq.Condition enrolledBetween(OffsetDateTime startDate, OffsetDateTime endDate) {
        String enrolledAt = "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName();
        org.jooq.Condition cond = DSL.trueCondition();
        if (startDate != null) {
            cond = cond.and(DSL.condition(
                    enrolledAt + " >= parseDateTime64BestEffort(?)", startDate.toString()));
        }
        if (endDate != null) {
            cond = cond.and(DSL.condition(
                    enrolledAt + " <= parseDateTime64BestEffort(?)", endDate.toString()));
        }
        return cond;
    }

    /**
     * RI-36 event_time cohort guard (Service Workflow step analytics): restrict pi to patients with a
     * protocol-MATCHED inbound event (matcher_event_logs.processing_status='MATCHED') by clinical
     * event_time in [startDate,endDate] — the SAME cohort the compliance cards/transactions use
     * (ProtocolInstanceRepositoryImpl.findByProtocolDefinitionIdWithActivityBetween). Replaces the
     * enrolled_at scoping so the per-action step breakdown is on the clinical clock and consistent
     * with the rest of the Compliance page. Null dates leave that bound open.
     */
    private org.jooq.Condition matchedActivityBetween(OffsetDateTime startDate, OffsetDateTime endDate) {
        return matchedActivityBetween(null, startDate, endDate);
    }

    private org.jooq.Condition matchedActivityBetween(String district,
                                                      OffsetDateTime startDate, OffsetDateTime endDate) {
        String pid = "pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName();
        StringBuilder sql = new StringBuilder(
                pid + " IN (SELECT iel.subject FROM inbound_event_logs iel" + finalClause()
                + " WHERE iel.status = 'ACCEPTED' AND iel.subject != ''"
                + " AND " + MatcherEventLogRepositoryImpl.matchedByMatcher(finalClause()));
        java.util.List<Object> binds = new java.util.ArrayList<>();
        if (district != null && !district.isBlank()) {
            sql.append(" AND iel.facility_id IN (SELECT facility_id FROM facility" + finalClause()
                    + " WHERE _is_deleted = 0 AND lower(district_name) = lower(?))");
            binds.add(district);
        }
        if (startDate != null) {
            sql.append(" AND iel.event_time >= parseDateTime64BestEffort(?)");
            binds.add(startDate.toString());
        }
        if (endDate != null) {
            sql.append(" AND iel.event_time <= parseDateTime64BestEffort(?)");
            binds.add(endDate.toString());
        }
        sql.append(")");
        return DSL.condition(sql.toString(), binds.toArray());
    }

    @Override
    public List<Object[]> findStepComplianceByFacility() {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var patientFacility = MV_PATIENT_FACILITY_LATEST.as("pf");
        var deviations = finalAs(DEVIATIONS, "d");

        return dsl.select(
                    DSL.field("pf.facility_id").as("facility_id"),
                    uniq("si.id").as("total_steps"),
                    completedStepsAggregate("si")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(patientFacility).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(deviations).on(DSL.condition("d.step_instance_id = si.id"))
                .where(DSL.field("pf.facility_id").ne(""))
                .groupBy(DSL.field("pf.facility_id"))
                .fetch()
                .map(r -> toComplianceRow(r, "facility_id"));
    }

    @Override
    public List<Object[]> findStepComplianceByPractitioner() {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var practitionerPairs = practitionerPairsSubquery();
        var deviations = finalAs(DEVIATIONS, "d");

        return dsl.select(
                    DSL.field("iel.practitioner_ref").as("practitioner_ref"),
                    uniq("si.id").as("total_steps"),
                    completedStepsAggregate("si")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(practitionerPairs).on(DSL.condition(
                        "iel.subject = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(deviations).on(DSL.condition("d.step_instance_id = si.id"))
                .where(DSL.field("iel.practitioner_ref").ne(""))
                .groupBy(DSL.field("iel.practitioner_ref"))
                .fetch()
                .map(r -> toComplianceRow(r, "practitioner_ref"));
    }

    @Override
    public List<Object[]> findStepComplianceByPractitionerFiltered(OffsetDateTime startDate,
                                                                    OffsetDateTime endDate,
                                                                    String facilityId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var practitionerPairs = practitionerPairsSubqueryFiltered(startDate, endDate, facilityId);
        var deviations = finalAs(DEVIATIONS, "d");

        // Date range now narrows the step set to enrollments in the period (so "Step
        // Completion %" reflects the cohort being viewed, not all-time step rows).
        return dsl.select(
                    DSL.field("iel.practitioner_ref").as("practitioner_ref"),
                    uniq("si.id").as("total_steps"),
                    completedStepsAggregate("si")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(practitionerPairs).on(DSL.condition(
                        "iel.subject = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(deviations).on(DSL.condition("d.step_instance_id = si.id"))
                .where(DSL.field("iel.practitioner_ref").ne(""))
                .and(enrolledBetween(startDate, endDate))
                .groupBy(DSL.field("iel.practitioner_ref"))
                .fetch()
                .map(r -> toComplianceRow(r, "practitioner_ref"));
    }

    @Override
    public List<Object[]> findStepComplianceByPractitionerForProtocol(OffsetDateTime startDate,
                                                                       OffsetDateTime endDate,
                                                                       String facilityId,
                                                                       UUID protocolDefinitionId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var practitionerPairs = practitionerPairsSubqueryFiltered(startDate, endDate, facilityId);
        var deviations = finalAs(DEVIATIONS, "d");

        return dsl.select(
                    DSL.field("iel.practitioner_ref").as("practitioner_ref"),
                    uniq("si.id").as("total_steps"),
                    completedStepsAggregate("si")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(practitionerPairs).on(DSL.condition(
                        "iel.subject = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(deviations).on(DSL.condition("d.step_instance_id = si.id"))
                .where(DSL.field("iel.practitioner_ref").ne(""))
                .and(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefinitionId.toString()))
                .and(enrolledBetween(startDate, endDate))
                .groupBy(DSL.field("iel.practitioner_ref"))
                .fetch()
                .map(r -> toComplianceRow(r, "practitioner_ref"));
    }

    @Override
    public List<String> findPatientIdsByProtocolDefinitionId(UUID protocolDefinitionId) {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        return dsl.selectDistinct(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .from(pi)
                  .where(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefinitionId.toString()))
                  .fetch(0, String.class);
    }

    @Override
    public Object[] aggregateStepMetrics(UUID protocolDefinitionId) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");

        org.jooq.Record r = dsl.select(stepMetricsFields())
                .from(pi)
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefinitionId.toString()))
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateStepMetricsByFacility(String facilityId) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = MV_PATIENT_FACILITY_LATEST.as("pf");

        org.jooq.Record r = dsl.select(stepMetricsFields())
                .from(pi)
                .join(pf).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.field("pf.facility_id").eq(facilityId))
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateStepMetricsByDistrict(String district) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = MV_PATIENT_FACILITY_LATEST.as("pf");

        org.jooq.Record r = dsl.select(stepMetricsFields())
                .from(pi)
                .join(pf).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.condition("pf.facility_id IN (SELECT facility_id FROM facility" + finalClause()
                        + " WHERE _is_deleted = 0 AND lower(district_name) = lower(?))", district))
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateStepMetricsByProtocolAndFacility(UUID protocolDefinitionId, String facilityId) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = MV_PATIENT_FACILITY_LATEST.as("pf");

        org.jooq.Record r = dsl.select(stepMetricsFields())
                .from(pi)
                .join(pf).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefinitionId.toString()))
                .and(DSL.field("pf.facility_id").eq(facilityId))
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateStepMetricsAll() {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");

        org.jooq.Record r = dsl.select(stepMetricsFields())
                .from(pi)
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L};
    }
}
